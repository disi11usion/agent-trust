package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class EvidenceIntegrationTest extends EvidenceTestSupport {
    @Autowired
    CriticalGateway gateway;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    CallJournal journal;

    @Autowired
    PlatformKeys keys;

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
                evidence, journal, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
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
}
