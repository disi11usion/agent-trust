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
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class QuoteLineageIntegrationTest extends EvidenceTestSupport {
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
