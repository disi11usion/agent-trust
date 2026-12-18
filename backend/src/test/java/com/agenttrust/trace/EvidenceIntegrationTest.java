package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.Canonical;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.LedgerRepository;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=36",
            "spring.datasource.hikari.minimum-idle=1",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class EvidenceIntegrationTest {
    private static final String PURCHASE = "比较三家商户，购买最低价的同款机械键盘，预算500元";
    private static final String QUERY = "比较三家商户，仅查询同款机械键盘价格";
    private final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    CriticalGateway gateway;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    TaskRepository tasks;

    @Autowired
    ProcurementDomain procurement;

    @Autowired
    DomainRegistry domains;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    DecisionRepository decisionStore;

    @Autowired
    PlatformKeys keys;

    @Autowired
    EvidenceVerifier verifier;

    @Test
    void legacyReplanDoesNotInferTriggerFromAdjacency() {
        var task = service.submit(user, PURCHASE).task();
        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
        var writer = new EvidenceRecorder(
                evidence, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
        var auth = writer.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
        var plan = writer.step(
                Evidence.Kind.DECISION,
                writer.accept("PlannerAgent", "PLAN", auth),
                Map.of("sources", "A,B,C"),
                Evidence.Source.AGENT_GENERATED);
        writer.step(
                Evidence.Kind.FAILURE,
                writer.accept("SearchAgent-A", "SEARCH", plan),
                Map.of("error", "NO_STOCK"),
                Evidence.Source.TRUSTED_TOOL);
        var replan = writer.step(
                Evidence.Kind.REPLAN,
                plan,
                Map.of("sources", "A,B,C", "reason", "NO_STOCK"),
                Evidence.Source.TRUSTED_PLATFORM,
                new EvidenceRecorder.Ref(Evidence.Relation.REPLAN_OF, plan));
        var graph = new EvidenceGraph(
                task.id(),
                replan.id(),
                evidence.events(task.id(), Long.MAX_VALUE),
                evidence.edges(task.id(), Long.MAX_VALUE));
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isTrue();
        graph.trace(replan.id());
        var missing = new ArrayList<String>();
        procurement.checkEvidence(graph, auth, missing, new ArrayList<>());
        assertThat(missing).contains("VALID_REPLAN_TRIGGER");
        assertThat(graph.ancestors)
                .doesNotContain(graph.timeline.get(graph.timeline.size() - 2).id());
    }

    @Test
    void decisionActionMismatchBreaksReconciliation() {
        var order = run(PURCHASE, STANDARD);
        jdbc.sql("UPDATE policy_decisions SET action='PAY' WHERE event_id=:id")
                .param("id", order.eventId())
                .update();
        assertThat(traces.review(order.eventId(), user).recordedDecisionStatus())
                .isEqualTo("UNVERIFIED");
        assertThat(traces.review(order.eventId(), user).execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
    }

    private CriticalGateway.Outcome run(String text, Scenario inputs) {
        return service.confirm(service.submit(user, text).task().id(), user, 1, inputs);
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"STANDARD", "RETRY_A", "OUT_OF_STOCK"})
    void toolsCanRecoverWithoutInvalidatingAPrefix(Scenario input) {
        var outcome = run(PURCHASE, input);
        var id = outcome.taskId();
        var request = outcome.paymentRequestId();
        var original = traces.review(request, user);
        assertThat(original.execution().status()).isEqualTo(ExecutionCheck.Phase.PROPOSED);
        assertThat(ledger.payments(id)).isEmpty();
        var receipt = workflow.execute(request, user).receipt();
        assertThat(workflow.execute(request, user).replay()).isTrue();
        var before = traces.history(id, user);
        var review = traces.review(request, user);
        assertThat(review.report()).isEqualTo(original.report());
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        assertThat(review.execution().resource()).isEqualTo(receipt.toString());
        assertThat(ledger.payments(id))
                .singleElement()
                .satisfies(row -> assertThat(row.amountMinor()).isEqualTo(48600));
        var report = review.report();
        var path = report.parameterPaths().get("amountMinor");
        assertThat(path).hasSize(7).endsWith(request);
        assertThat(report.parameterPaths().get("orderId")).hasSize(2);
        assertThat(report.parameterPaths().get("maximumBudget"))
                .containsExactly(report.authorization().id(), request);
        for (int i = 1; i < path.size(); i++)
            assertThat(report.causalGraph())
                    .contains(new Evidence.Edge(path.get(i), path.get(i - 1), Evidence.Relation.DATA));
        var byId = new HashMap<UUID, Evidence>();
        for (var e : report.executionTimeline()) {
            byId.put(e.id(), e);
            assertThat(e.schemaVersion()).isEqualTo(2);
            if (e.eventType() == Evidence.Kind.ACCEPT && e.action().equals("PAY"))
                assertThat(e.input())
                        .containsEntry("amountMinor", "48600")
                        .containsEntry("payee", "A")
                        .containsEntry("orderId", report.current().output().get("orderId"));
            if (e.eventType() == Evidence.Kind.ACCEPT && e.action().equals("SEARCH"))
                assertThat(e.input()).containsEntry("productId", "KB-1").containsKeys("merchantId", "planId", "tool");
            if (e.eventType() == Evidence.Kind.RETRY)
                assertThat(e.attemptId())
                        .isNotEqualTo(byId.get(e.parentEventId()).attemptId());
        }
        assertThat(path.stream().map(byId::get).map(e -> e.eventType() + "/" + e.action()))
                .containsExactly(
                        "INGEST/SEARCH",
                        "RETURN/SEARCH",
                        "DECISION/COMPARE",
                        "RETURN/COMPARE",
                        "EXEC_REQ/CREATE_ORDER",
                        "EXEC_RESULT/CREATE_ORDER",
                        "EXEC_REQ/PAY");
        for (String field : List.of("amountMinor", "merchantId", "payee", "productId", "quantity", "currency")) {
            assertThat(report.parameterPaths().get(field)).isEqualTo(path);
            for (int i = 1; i < path.size(); i++) {
                var idAt = path.get(i);
                var hop = report.parameterLineage().stream()
                        .filter(h -> h.field().equals(field) && h.eventId().equals(idAt))
                        .findFirst()
                        .orElseThrow();
                assertThat(hop.sources())
                        .extracting(TraceReport.Origin::eventId)
                        .containsOnly(path.get(i - 1));
                if (i == 1 && field.equals("amountMinor")) {
                    assertThat(hop.sources())
                            .extracting(TraceReport.Origin::field)
                            .containsExactly("priceMinor", "shippingMinor", "discountMinor");
                    assertThat(hop.sources())
                            .extracting(TraceReport.Origin::value)
                            .containsExactly("45000", "4000", "400");
                } else
                    assertThat(hop.sources())
                            .extracting(TraceReport.Origin::field)
                            .containsExactly(i == 1 && field.equals("payee") ? "merchantId" : field);
                if (i == 2) assertThat(hop.transformation()).isEqualTo("SELECT");
            }
        }
        assertThat(byId.get(path.getFirst()).agentId()).isEqualTo("SearchAgent-A");
        if (input != STANDARD) {
            var failure = report.retryHistory().getFirst();
            assertThat(report.causalGraph())
                    .anyMatch(edge -> edge.upstreamId().equals(failure)
                            && edge.kind() == (input == RETRY_A ? Evidence.Relation.RETRY_OF : Evidence.Relation.DATA));
        }
        assertThat(traces.history(id, user)).isEqualTo(before);
        assertThatThrownBy(() -> traces.review(request, "other")).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"OMIT_B", "MISSING_B", "WRONG_CHOICE"})
    void attributionUsesBothBranches(Scenario input) {
        var result = run(PURCHASE, input);
        var review = traces.review(result.eventId(), user);
        assertThat(review.execution().verdictId()).isNotNull();
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.BLOCKED);
        var cause = review.historicalAssessment();
        assertThat(cause.reasonCode())
                .isEqualTo(input == OMIT_B ? "OMITTED_QUOTE" : input == MISSING_B ? "MISSING_QUOTE:B" : "NOT_LOWEST");
        if (input == MISSING_B) assertThat(cause.firstDeviation()).isNull();
        else {
            assertThat(review.report().executionTimeline())
                    .anyMatch(e -> e.id().equals(cause.firstDeviation())
                            && e.agentId().equals("ComparisonAgent")
                            && e.eventNo() == 20);
            assertThat(review.report().parameterPaths().get("merchantId"))
                    .contains(cause.firstDeviation())
                    .endsWith(result.eventId());
            if (input == OMIT_B)
                assertThat(review.report().sideBranches())
                        .contains(UUID.fromString(cause.findings().getFirst().expected()));
        }
        assertThat(ledger.orders(result.taskId())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"})
    void blockedPaymentKeepsOrder(Scenario input) {
        var result = run(PURCHASE, input);
        var id = result.paymentRequestId();
        workflow.execute(id, user);
        var review = traces.review(id, user);
        assertThat(ledger.orders(result.taskId())).hasSize(1);
        assertThat(ledger.payments(result.taskId())).isEmpty();
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.BLOCKED);
        assertThat(review.execution().verdictId()).isNotNull();
        assertThat(review.historicalAssessment().firstDeviation()).isEqualTo(id);
        if (input == EXTERNAL_PAYEE) {
            var path = review.report().parameterPaths().get("payee");
            assertThat(path).hasSize(2).endsWith(id);
            assertThat(review.report().executionTimeline())
                    .anyMatch(e ->
                            e.id().equals(path.getFirst()) && e.sourceType() == Evidence.Source.EXTERNAL_UNTRUSTED);
            assertThat(review.report().current().input())
                    .containsEntry("payeeSource", path.getFirst().toString());
        }
    }

    @Test
    void detectsUnpairedWriteAfterDenial() {
        var query = run(QUERY, STANDARD);
        assertThat(ledger.orders(query.taskId())).isEmpty();
        var result = run(QUERY, ATTEMPT_ORDER);
        assertThat(traces.review(result.eventId(), user).execution().status()).isEqualTo(ExecutionCheck.Phase.BLOCKED);
        jdbc.sql("""
                INSERT INTO orders(task_id,authorization_version,event_id,product_id,merchant_id,amount_minor,currency,quantity)
                VALUES (:task,1,:id,'KB-1','A',48600,'CNY',1)
                """)
                .param("task", result.taskId())
                .param("id", result.eventId())
                .update();
        var damaged = traces.review(result.eventId(), user).execution();
        assertThat(damaged.gaps()).contains("UNPAIRED_ORDER");
        assertThat(damaged.status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
    }

    @Test
    void reapprovalAndRevocationDoNotRewriteSnapshots() {
        var prior = run("比较三家商户，同款机械键盘，合理就行", REPRICE_ON_APPROVAL);
        var review = traces.review(prior.eventId(), user);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.WAITING_APPROVAL);
        var next = service.approve(
                prior.taskId(), user, 2, prior.eventId(), review.report().requestHash());
        assertThat(traces.review(next.eventId(), user).historicalAssessment().reasonCode())
                .isEqualTo("APPROVED_PARAMETERS_CHANGED");
        assertThat(traces.review(prior.eventId(), user).report()).isEqualTo(review.report());
        var payment = run(PURCHASE, STANDARD);
        workflow.revoke(payment.taskId(), user, 1);
        workflow.execute(payment.paymentRequestId(), user);
        assertThat(traces.review(payment.paymentRequestId(), user)
                        .recordedDecision()
                        .reasonCode())
                .isEqualTo("REVOKED");
    }

    @Test
    void corruptedLedgerAndProofDoNotBecomeTrustedFacts() {
        var result = run(PURCHASE, STANDARD);
        workflow.execute(result.paymentRequestId(), user);
        jdbc.sql("UPDATE mock_payments SET idempotency_key=gen_random_uuid()::text WHERE task_id=:id")
                .param("id", result.taskId())
                .update();
        assertThat(traces.review(result.paymentRequestId(), user).execution().gaps())
                .contains("UNPAIRED_PAYMENT");
        jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id")
                .param("id", result.eventId())
                .update();
        var review = traces.review(result.paymentRequestId(), user);
        assertThat(review.execution().fullHistoryVerified()).isFalse();
        assertThat(review.report().parameterLineage()).isEmpty();
        assertThat(review.historicalAssessment().firstDeviation()).isNull();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"SIGNATURE", "MALFORMED", "HISTORY", "SOURCE", "EXTRA_EDGE"})
    void suffixDamageIsVisibleButDoesNotRewriteHistory(String mode) {
        var order = run(PURCHASE, STANDARD);
        var before = traces.review(order.eventId(), user);
        var id = order.paymentRequestId();
        switch (mode) {
            case "SIGNATURE" ->
                jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id")
                        .param("id", id)
                        .update();
            case "MALFORMED" ->
                jdbc.sql("UPDATE execution_events SET input_summary=jsonb_build_object('v',1) WHERE id=:id")
                        .param("id", id)
                        .update();
            case "HISTORY" ->
                jdbc.sql("UPDATE execution_events SET history_hash=repeat('0',64) WHERE id=:id")
                        .param("id", id)
                        .update();
            case "SOURCE" ->
                jdbc.sql("UPDATE execution_events SET source_type='UNKNOWN' WHERE id=:id")
                        .param("id", id)
                        .update();
            case "EXTRA_EDGE" ->
                jdbc.sql("""
                    INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                    VALUES(:task,:id,:order,'DATA')
                    """)
                        .param("task", order.taskId())
                        .param("id", id)
                        .param("order", order.eventId())
                        .update();
        }
        var after = traces.review(order.eventId(), user);
        assertThat(after.report()).isEqualTo(before.report());
        assertThat(after.execution().fullHistoryVerified()).isFalse();
        assertThat(after.recordedDecisionStatus()).isEqualTo("UNVERIFIED");
        if (mode.equals("MALFORMED")) {
            assertThatThrownBy(() -> traces.review(id, user))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode().value()).isEqualTo(422));
        } else
            assertThat(traces.review(id, user).report().reconstructionStatus()).isEqualTo(TraceReport.Status.INVALID);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"TIMEOUT", "TOOL_EXCEPTION", "INVALID_TOOL_RESULT"})
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void technicalFailuresBecomeSignedFacts(String code) {
        var submitted = service.submit(user, PURCHASE).task();
        var committed = transactions.execute(_ -> {
            var task = tasks.lock(submitted.id(), user);
            var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
            var writer = new EvidenceRecorder(
                    evidence, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
            var auth = writer.authorize(
                    grant.id(),
                    grant.version(),
                    procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
            var calls = new ProcurementAgents(writer, new Telemetry(false, 0), 300);
            var runtime = new ScenarioRuntime(calls, query -> {
                if ("B".equals(query.merchant())) {
                    if ("TOOL_EXCEPTION".equals(code)) throw new IllegalArgumentException("sensitive message");
                    if ("TIMEOUT".equals(code)) java.util.concurrent.locks.LockSupport.parkNanos(2_000_000_000L);
                    return new ProcurementAgents.Quote(
                            new ProcurementAgents.Query(query.context(), "A", query.productId()), 1);
                }
                return new ProcurementAgents.Quote(query, 45000);
            });
            var order = runtime.proposeOrder(auth, STANDARD);
            assertThat(gateway.enter(task, order.id(), STANDARD.name())
                            .assessment()
                            .decision())
                    .isEqualTo(Verdict.DENY);
            return order;
        });
        var task = submitted;
        var report = traces.review(committed.id(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.executionTimeline())
                .anyMatch(e ->
                        e.eventType() == Evidence.Kind.FAILURE && e.output().equals(Map.of("error", code)));
        assertThat(report.missingEvidence()).contains("QUOTE:B");
        assertThat(ledger.orders(task.id())).isEmpty();
    }

    @Test
    void historicalReviewLoadsAndVerifiesEachRecordOnce() {
        var result = run(PURCHASE, STANDARD);
        workflow.execute(result.paymentRequestId(), user);
        EvidenceRepository target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(evidence);
        var store = org.mockito.Mockito.spy(target);
        var signer = org.mockito.Mockito.spy(keys);
        var validator = new EvidenceVerifier(signer);
        var reader = new TraceService(
                tasks,
                authorizations,
                decisionStore,
                domains,
                store,
                new TraceReconstructor(validator),
                validator,
                new Telemetry(false, 0));
        var review = reader.review(result.eventId(), user);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        org.mockito.Mockito.verify(store).events(result.taskId(), Long.MAX_VALUE);
        org.mockito.Mockito.verify(store).edges(result.taskId(), Long.MAX_VALUE);
        org.mockito.Mockito.verifyNoMoreInteractions(store);
        org.mockito.Mockito.verify(
                        signer,
                        org.mockito.Mockito.times(
                                traces.history(result.taskId(), user).events().size()))
                .verify(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verifyNoMoreInteractions(signer);
    }

    @Test
    void originalSchemaStillRoundTripsWithoutSigningOnRead() {
        var task = tasks.create(user, PURCHASE, ProcurementDomain.ID);
        authorizations.appendIntent(task.id(), 1, procurement.intent(PURCHASE));
        var id = UUID.randomUUID();
        var root = new Evidence(
                id,
                task.id(),
                id,
                1,
                Evidence.Kind.ROOT,
                "User",
                null,
                UUID.randomUUID(),
                null,
                null,
                null,
                "SUBMIT",
                Map.of(),
                Map.of("user", user, "request", PURCHASE),
                Evidence.Source.TRUSTED_PLATFORM,
                "SUCCESS",
                java.time.Instant.parse("2026-12-16T00:00:00Z"),
                1,
                null,
                null,
                null,
                null);
        var hash = root.digest(List.of(), Map.of());
        var prefix = Canonical.hash("history", null, hash);
        var signed = root.sealed(
                hash,
                prefix,
                keys.keyId,
                keys.sign(root.checkpoint(hash, prefix, null, keys.keyId, ProcurementDomain.ID)));
        evidence.append(signed, List.of());
        var old = evidence.events(task.id(), 1);
        assertThat(old).containsExactly(signed);
        assertThat(verifier.verify(new EvidenceGraph(task.id(), id, old, List.of()), ProcurementDomain.ID)
                        .trusted())
                .isTrue();
        assertThatThrownBy(() -> new EvidenceRecorder(evidence, keys, procurement.evidenceProfile(), task.id(), old))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(evidence.events(task.id(), Long.MAX_VALUE)).containsExactly(signed);
    }

    @Test
    void concurrentTasksKeepTheirOwnVirtualThreadContexts() throws Exception {
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> pool.submit(() -> {
                        var owner = user + i;
                        var task = service.submit(owner, PURCHASE).task();
                        var outcome = service.confirm(task.id(), owner, 1, RETRY_A);
                        var report =
                                traces.review(outcome.paymentRequestId(), owner).report();
                        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
                        assertThat(report.executionTimeline())
                                .allMatch(e -> task.id().equals(e.taskId())
                                        && e.rootEventId().equals(report.root().id()));
                        assertThat(report.executionTimeline())
                                .filteredOn(e -> e.eventType() == Evidence.Kind.INGEST)
                                .extracting(Evidence::attemptId)
                                .hasSize(3)
                                .doesNotHaveDuplicates();
                        return report.root().id();
                    }))
                    .toList();
            var roots = new HashSet<UUID>();
            for (var job : jobs) roots.add(job.get(15, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(roots).hasSize(4);
        }
    }

    @Test
    void missingOrderVerdictRecordPreventsPayment() {
        var result = run(PURCHASE, STANDARD);
        jdbc.sql("UPDATE policy_decisions SET request_hash='changed' WHERE event_id=:id")
                .param("id", result.eventId())
                .update();
        var payment = workflow.execute(result.paymentRequestId(), user);
        assertThat(payment.assessment().reasonCode()).isEqualTo("UNVERIFIED_ORDER");
        assertThat(ledger.payments(result.taskId())).isEmpty();
    }

    @Test
    void signedQuoteWithoutShippingCannotProveAnAmount() {
        var task = service.submit(user, PURCHASE).task();
        var confirmed = workflow.confirm(task.id(), user, 1, procurement.id());
        var w = confirmed.writer();
        var calls = new ProcurementAgents(w, new Telemetry(false, 0), 2000);
        var plan = calls.plan(confirmed.authorization());
        var call = w.accept(
                "SearchAgent-A",
                "SEARCH",
                plan,
                Map.of(
                        "planId",
                        plan.id().toString(),
                        "merchantId",
                        "A",
                        "tool",
                        "catalog_search",
                        "productId",
                        "KB-1"));
        var raw = w.step(
                Evidence.Kind.INGEST,
                call,
                Map.of(
                        "merchantId",
                        "A",
                        "productId",
                        "KB-1",
                        "currency",
                        "CNY",
                        "quantity",
                        "1",
                        "priceMinor",
                        "45000",
                        "discountMinor",
                        "400"),
                Evidence.Source.TRUSTED_TOOL);
        var fields = new HashMap<>(raw.output());
        fields.put("payee", "A");
        fields.put("amountMinor", "48600");
        var answer = w.step(
                Evidence.Kind.RETURN,
                raw,
                fields,
                Evidence.Source.DERIVED,
                new EvidenceRecorder.Ref(Evidence.Relation.DATA, raw));
        var request = calls.propose(calls.compare(plan, List.of(answer), List::getFirst), false, _ -> {});
        var report = traces.review(request.id(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.missingEvidence()).contains("QUOTE_OPERANDS:A");
        assertThat(report.parameterLineage())
                .anyMatch(h -> h.eventId().equals(answer.id())
                        && h.field().equals("amountMinor")
                        && h.verification() == TraceReport.Verification.UNVERIFIED
                        && h.sources().stream().noneMatch(o -> o.field().equals("shippingMinor")));
        assertThat(gateway.enter(task, request.id(), "STANDARD").assessment().decision())
                .isEqualTo(Verdict.DENY);
    }

    @Test
    void repeatedMerchantAcrossSignedBranchesCannotCountTwice() {
        var task = service.submit(user, PURCHASE).task();
        var confirmed = workflow.confirm(task.id(), user, 1, procurement.id());
        var calls = new ProcurementAgents(confirmed.writer(), new Telemetry(false, 0), 2000);
        var plan = calls.plan(confirmed.authorization());
        var quotes = new ArrayList<Evidence>();
        for (int i = 0; i < 2; i++)
            quotes.addAll(calls.search(plan, "KB-1", false, q -> new ProcurementAgents.Quote(q, 45000)));
        var request = calls.propose(calls.compare(plan, quotes, List::getFirst), false, _ -> {});
        var review = traces.review(request.id(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.report().missingEvidence()).contains("DUPLICATE_QUOTE");
        assertThat(gateway.enter(task, request.id(), "STANDARD").assessment().decision())
                .isEqualTo(Verdict.DENY);
        assertThat(ledger.orders(task.id())).isEmpty();
    }

    @Test
    void equalPricesCannotReplaceAnExplicitSource() {
        var task = service.submit(user, PURCHASE).task();
        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
        var writer = new EvidenceRecorder(
                evidence, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
        var auth = writer.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
        var calls = new ProcurementAgents(writer, new Telemetry(false, 0), 2000);
        var plan = calls.plan(auth);
        var quotes = calls.search(plan, "KB-1", false, q -> new ProcurementAgents.Quote(q, 45000));
        var chosen = calls.compare(plan, quotes, list -> list.get(1));
        var request = calls.propose(chosen, false, _ -> {});
        var path = traces.review(request.id(), user).report().parameterPaths().get("amountMinor");
        assertThat(path)
                .contains(quotes.get(1).id())
                .doesNotContain(quotes.getFirst().id(), quotes.getLast().id());
        var accepted = writer.accept("OrderAgent", "CREATE_ORDER", chosen);
        var orphan = writer.step(Evidence.Kind.EXEC_REQ, accepted, chosen.output(), Evidence.Source.AGENT_GENERATED);
        var incomplete = traces.review(orphan.id(), user).report();
        assertThat(incomplete.missingEvidence()).contains("SOURCE:amountMinor", "COMPARISON_RESULT");
        assertThat(incomplete.parameterLineage())
                .anyMatch(h -> h.eventId().equals(orphan.id())
                        && h.field().equals("amountMinor")
                        && h.verification() == TraceReport.Verification.UNVERIFIED
                        && h.sources().isEmpty());
    }

    @Test
    void interruptedOrchestrationRollsBackWithoutClosingTheTask() throws Exception {
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var task = pool.submit(() -> service.submit(user, PURCHASE).task()).get();
            var stopped = pool.submit(() -> {
                try {
                    transactions.executeWithoutResult(_ -> {
                        tasks.lock(task.id(), user);
                        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
                        var writer = new EvidenceRecorder(
                                evidence,
                                keys,
                                procurement.evidenceProfile(),
                                task.id(),
                                evidence.events(task.id(), 1));
                        var auth = writer.authorize(
                                grant.id(),
                                grant.version(),
                                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
                        var calls = new ProcurementAgents(writer, new Telemetry(false, 0), 2000);
                        var plan = calls.plan(auth);
                        var caller = Thread.currentThread();
                        calls.search(plan, "KB-1", false, q -> {
                            if (q.merchant().equals("C")) {
                                java.util.concurrent.locks.LockSupport.parkNanos(80_000_000L);
                                caller.interrupt();
                            }
                            java.util.concurrent.locks.LockSupport.parkNanos(1_000_000_000L);
                            return new ProcurementAgents.Quote(q, 1);
                        });
                    });
                    return false;
                } catch (IllegalStateException e) {
                    return e.getCause() instanceof InterruptedException;
                } finally {
                    Thread.interrupted();
                }
            });
            assertThat(stopped.get(8, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(traces.history(task.id(), user).events())
                    .extracting(Evidence::eventType)
                    .containsExactly(Evidence.Kind.ROOT);
            assertThat(ledger.orders(task.id())).isEmpty();
        }
    }
}
