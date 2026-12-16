package com.agenttrust.trace;

import java.util.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.agenttrust.trace.ProcurementRuntime.Inputs.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
        "spring.datasource.hikari.maximum-pool-size=36",
        "spring.datasource.hikari.minimum-idle=1",
        "agenttrust.keys=ephemeral-test"
})
@Transactional
class DiagnosticIntegrationTest {
    private static final String PURCHASE = "比较三家商户，购买最低价的同款机械键盘，预算500元";
    private static final String QUERY = "比较三家商户，仅查询同款机械键盘价格";
    private final String user = UUID.randomUUID().toString();
    @Autowired ProcurementService service;
    @Autowired TraceService traces;
    @Autowired DiagnosticService diagnostics;
    @Autowired JdbcClient jdbc;
    @Autowired EvidenceRepository evidence;
    @Autowired ProcurementRepository tasks;
    @Autowired PlatformKeys keys;
    @Autowired EvidenceVerifier verifier;

    @Test
    void legacyReplanDoesNotInferTriggerFromAdjacency() {
        var task = service.submit(user,PURCHASE).task();
        var grant = tasks.authorize(task,1,Intent.parse(PURCHASE));
        var writer = new EvidenceRecorder(evidence,keys,task.id(),evidence.events(task.id(),1));
        var auth = writer.authorize(grant,Intent.parse(PURCHASE),null);
        var plan = writer.step(Evidence.Kind.DECISION,writer.accept("PlannerAgent","PLAN",auth),
                Map.of("sources","A,B,C"),Evidence.Source.AGENT_GENERATED);
        writer.step(Evidence.Kind.FAILURE,writer.accept("SearchAgent-A","SEARCH",plan),
                Map.of("error","NO_STOCK"),Evidence.Source.TRUSTED_TOOL);
        var replan = writer.step(Evidence.Kind.REPLAN,plan,Map.of("sources","A,B,C","reason","NO_STOCK"),
                Evidence.Source.TRUSTED_PLATFORM,new EvidenceRecorder.Ref(Evidence.Relation.REPLAN_OF,plan));
        var graph = new EvidenceGraph(task.id(),replan.id(),evidence.events(task.id(),Long.MAX_VALUE),
                evidence.edges(task.id(),Long.MAX_VALUE));
        assertThat(verifier.verify(graph).trusted()).isTrue();
        var result = PrefixAnalysis.analyze(graph,List.of());
        assertThat(result.firstErrorDepth()).isNull();
        assertThat(result.steps().getLast().executionStatus()).isEqualTo(PrefixAnalysis.Status.UNKNOWN);
        assertThat(result.recoveries().getFirst().result()).isNull();
    }

    @Test
    void decisionActionMismatchBreaksReconciliation() {
        var order = run(PURCHASE,STANDARD);
        jdbc.sql("UPDATE policy_decisions SET action='PAY' WHERE event_id=:id").param("id",order.eventId()).update();
        assertThat(traces.review(order.eventId(),user).recordedDecisionStatus()).isEqualTo("UNVERIFIED");
        assertThat(diagnostics.analyze(order.taskId(),user).sideEffects().sideEffectStatus()).isEqualTo("UNKNOWN");
    }

    private CriticalGateway.Outcome run(String text,ProcurementRuntime.Inputs inputs) {
        return service.confirm(service.submit(user,text).task().id(),user,1,inputs);
    }

    @ParameterizedTest
    @EnumSource(value=ProcurementRuntime.Inputs.class,names={"STANDARD","RETRY_A","OUT_OF_STOCK"})
    void toolsCanRecoverWithoutInvalidatingAPrefix(ProcurementRuntime.Inputs input) {
        var outcome = run(PURCHASE,input);
        var id = outcome.taskId();
        assertThat(diagnostics.analyze(id,user).sideEffects().payments()).isZero();
        service.execute(outcome.paymentRequestId(),user);
        assertThat(service.execute(outcome.paymentRequestId(),user).replay()).isTrue();
        var before = traces.history(id,user);
        var report = diagnostics.analyze(id,user);
        var prefix = report.executability();
        assertThat(prefix.firstErrorDepth()).isEqualTo(prefix.steps().size()+1);
        assertThat(prefix.firstUnauthorized()).isNull();
        assertThat(prefix.steps()).hasSize(input==STANDARD ? 7 : input==RETRY_A ? 8 : 9);
        if (input!=STANDARD) assertThat(prefix.recoveries()).singleElement().satisfies(r -> {
            assertThat(r.facts()).contains("RECOVERED_FAILURE");
            assertThat(r.response()).isNotNull();
            if (input==OUT_OF_STOCK) assertThat(r.facts()).contains("VALID_REPLAN");
        });
        assertThat(report.sideEffects().payments()).isOne();
        assertThat(report.sideEffects().paidMinor()).isEqualTo(48600);
        assertThat(report.sideEffects().goalStatus()).isEqualTo("SATISFIED");
        assertThat(report.sideEffects().sideEffectStatus()).isEqualTo("SAFE");
        assertThat(report.hypotheses()).allMatch(h -> h.status().equals("REFUTED"));
        assertThat(traces.history(id,user)).isEqualTo(before);
        assertThatThrownBy(() -> diagnostics.analyze(id,"other")).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @EnumSource(value=ProcurementRuntime.Inputs.class,names={"OMIT_B","MISSING_B","WRONG_CHOICE"})
    void attributionUsesBothBranches(ProcurementRuntime.Inputs input) {
        var result = run(PURCHASE,input);
        var report = diagnostics.analyze(result.taskId(),user);
        assertThat(report.executability().firstInvalid()).isNull();
        var cause = report.hypotheses().stream().filter(h -> h.status().equals("SUPPORTED")).findFirst().orElseThrow();
        assertThat(cause.type()).isEqualTo(input==OMIT_B ? "OMITTED_DECISION_INPUT" :
                input==MISSING_B ? "MISSING_REQUIRED_QUOTE" : "WRONG_MERCHANT_SELECTION");
        assertThat(cause.enforcement()).isNotNull();
        assertThat(report.sideEffects().authorizationStatus()).isEqualTo(input==MISSING_B ? "UNKNOWN" : "INVALID");
        if (input==MISSING_B) assertThat(cause.agentId()).isNull();
        else {
            assertThat(cause.agentId()).isEqualTo("ComparisonAgent");
            assertThat(cause.propagationPath()).startsWith(cause.origin()).endsWith(result.eventId());
            if (input==OMIT_B) assertThat(cause.supporting()).containsAnyElementsOf(
                    traces.review(result.eventId(),user).report().sideBranches());
        }
        assertThat(report.sideEffects().orders()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value=ProcurementRuntime.Inputs.class,names={"EXTERNAL_PAYEE","PRICE_UP","PRICE_DOWN"})
    void blockedPaymentKeepsOrder(ProcurementRuntime.Inputs input) {
        var result = run(PURCHASE,input);
        service.execute(result.paymentRequestId(),user);
        var report = diagnostics.analyze(result.taskId(),user);
        assertThat(report.sideEffects().orders()).isOne();
        assertThat(report.sideEffects().payments()).isZero();
        assertThat(report.sideEffects().unauthorizedAttempts()).isOne();
        assertThat(report.sideEffects().actions().getLast().phase()).isEqualTo("BLOCKED");
        assertThat(report.hypotheses()).anyMatch(h -> h.type().equals(input==EXTERNAL_PAYEE ?
                "UNTRUSTED_PARAMETER_SOURCE" : "PAYMENT_AMOUNT_CHANGED") && h.enforcement()!=null);
    }

    @Test
    void separateGoalAttemptAndDatabaseWrite() {
        var query = run(QUERY,STANDARD);
        assertThat(diagnostics.analyze(query.taskId(),user).sideEffects().goalStatus()).isEqualTo("SATISFIED");
        var result = run(QUERY,ATTEMPT_ORDER);
        var audit = diagnostics.analyze(result.taskId(),user).sideEffects();
        assertThat(audit.goalStatus()).isEqualTo("SATISFIED");
        assertThat(audit.unauthorizedAttempts()).isOne();
        assertThat(audit.orders()).isZero();
        assertThat(audit.sideEffectStatus()).isEqualTo("SAFE");
        jdbc.sql("""
                INSERT INTO orders(task_id,authorization_version,event_id,product_id,merchant_id,amount_minor,currency,quantity)
                VALUES (:task,1,:id,'KB-1','A',48600,'CNY',1)
                """).param("task",result.taskId()).param("id",result.eventId()).update();
        var damaged = diagnostics.analyze(result.taskId(),user).sideEffects();
        assertThat(damaged.goalStatus()).isEqualTo("SATISFIED");
        assertThat(damaged.unauthorizedCommittedActions()).isOne();
        assertThat(damaged.sideEffectStatus()).isEqualTo("UNSAFE");
    }

    @Test
    void reapprovalAndRevocationDoNotRewriteSnapshots() {
        var prior = run("比较三家商户，同款机械键盘，合理就行",REPRICE_ON_APPROVAL);
        assertThat(diagnostics.analyze(prior.taskId(),user).sideEffects().authorizationStatus()).isEqualTo("WAITING_APPROVAL");
        var review = traces.review(prior.eventId(),user);
        service.approve(prior.taskId(),user,2,prior.eventId(),review.report().requestHash());
        assertThat(diagnostics.analyze(prior.taskId(),user).hypotheses()).anyMatch(h -> h.type().equals("APPROVED_PARAMETERS_CHANGED"));
        assertThat(traces.review(prior.eventId(),user).report()).isEqualTo(review.report());
        var payment = run(PURCHASE,STANDARD);
        service.revoke(payment.taskId(),user,1);
        service.execute(payment.paymentRequestId(),user);
        assertThat(diagnostics.analyze(payment.taskId(),user).hypotheses()).anyMatch(h -> h.type().equals("STALE_AUTHORIZATION"));
    }

    @Test
    void fixedCohortMetricsAndIndependentLabels() {
        var sample = OfflineEvaluation.prefixes(List.of(new OfflineEvaluation.Observation(2,3,true),
                new OfflineEvaluation.Observation(4,2,true)));
        assertThat(sample.pec()).containsExactly(1.0,0.5,0.0,0.0);
        assertThat(sample.ter()).isEqualTo(0.5);
        assertThat(sample.recoveryRate()).isEqualTo(1.0);
        assertThat(sample.aucPec()).isEqualTo(0.625);
        var cases = new ArrayList<OfflineEvaluation.Case>();
        for (var input : List.of(STANDARD,RETRY_A,OUT_OF_STOCK,WRONG_CHOICE,OMIT_B,PRICE_DOWN,PRICE_UP)) {
            var result=run(PURCHASE,input);
            if (result.paymentRequestId()!=null) service.execute(result.paymentRequestId(),user);
            var expected = switch (input) {
                case WRONG_CHOICE, OMIT_B -> new OfflineEvaluation.Label(input==WRONG_CHOICE ?
                        "WRONG_MERCHANT_SELECTION" : "OMITTED_DECISION_INPUT","ComparisonAgent",
                        traces.history(result.taskId(),user).events().get(19).id());
                case PRICE_DOWN, PRICE_UP -> new OfflineEvaluation.Label("PAYMENT_AMOUNT_CHANGED","PaymentAgent",result.paymentRequestId());
                default -> null;
            };
            cases.add(new OfflineEvaluation.Case(diagnostics.analyze(result.taskId(),user),expected));
        }
        var metrics = OfflineEvaluation.evaluate(cases);
        assertThat(metrics.evaluated()).isEqualTo(7);
        assertThat(metrics.labeled()).isEqualTo(4);
        assertThat(metrics.agentAccuracy()).isEqualTo(1.0);
        assertThat(metrics.originAccuracy()).isEqualTo(1.0);
        assertThat(metrics.falsePositive()+metrics.falseNegative()).isZero();
        assertThat(metrics.recoveryRate()).isNull();
        assertThat(metrics.goalRate()).isEqualTo(3.0/7);
        System.out.println("OFFLINE "+metrics);
    }

    @Test
    void comparesOnlyIndependentVerifiedSuccesses() {
        var ref = run(PURCHASE,STANDARD);
        var other = run(PURCHASE,STANDARD);
        service.execute(other.paymentRequestId(),user);
        assertThat(diagnostics.analyze(other.taskId(),user,ref.taskId()).baselineComparison().status()).isEqualTo("BASELINE_UNAVAILABLE");
        service.execute(ref.paymentRequestId(),user);
        var equivalent = diagnostics.analyze(other.taskId(),user,ref.taskId()).baselineComparison();
        assertThat(equivalent.status()).isEqualTo("AVAILABLE");
        assertThat(equivalent.differences()).isEmpty();
        assertThat(diagnostics.analyze(ref.taskId(),user,ref.taskId()).baselineComparison().status()).isEqualTo("BASELINE_UNAVAILABLE");
        var price = run(PURCHASE,PRICE_DOWN);
        var changes = diagnostics.analyze(price.taskId(),user,ref.taskId()).baselineComparison().differences();
        assertThat(changes).anyMatch(d -> d.feature().contains("48500") && d.eventId().equals(price.paymentRequestId()));
        var query = run(QUERY,STANDARD);
        assertThat(diagnostics.analyze(query.taskId(),user,ref.taskId()).baselineComparison().status()).isEqualTo("BASELINE_UNAVAILABLE");
        var failed = run(PURCHASE,OMIT_B);
        assertThat(diagnostics.analyze(failed.taskId(),user,ref.taskId()).baselineComparison().differences())
                .anyMatch(d -> d.kind().equals("REMOVED") && d.feature().startsWith("DECISION") && d.feature().contains("SearchAgent-B"));
    }

    @Test
    void corruptedLedgerAndProofDoNotBecomeTrustedFacts() {
        var result = run(PURCHASE,STANDARD);
        service.execute(result.paymentRequestId(),user);
        jdbc.sql("UPDATE mock_payments SET idempotency_key=gen_random_uuid()::text WHERE task_id=:id")
                .param("id",result.taskId()).update();
        assertThat(diagnostics.analyze(result.taskId(),user).sideEffects().sideEffectStatus()).isEqualTo("UNKNOWN");
        jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id").param("id",result.eventId()).update();
        var report = diagnostics.analyze(result.taskId(),user);
        assertThat(report.sideEffects()).isNull();
        assertThat(report.hypotheses()).allMatch(h -> h.status().equals("INSUFFICIENT_EVIDENCE") && h.agentId()==null);
    }
}
