package com.agenttrust.procurement.demo;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.ProcurementAgents.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.function.Function;

/**
 * Deterministic local simulation of the procurement agents. A {@link Scenario} fixes the catalog prices and
 * the deliberate faults (wrong choice, omitted quote, external payee, changed amount) the demo shows.
 */
public final class ScenarioRuntime {
    private final ProcurementAgents calls;
    private final Function<Query, Quote> catalog;

    public ScenarioRuntime(EvidenceRecorder writer) {
        this(writer, new Telemetry(false, 0));
    }

    public ScenarioRuntime(EvidenceRecorder writer, Telemetry telemetry) {
        this(new ProcurementAgents(writer, telemetry, 2000), null);
    }

    public ScenarioRuntime(ProcurementAgents calls, Function<Query, Quote> catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    public Evidence proposeOrder(Evidence authorization, Scenario inputs) {
        var returned = compare(authorization, inputs);
        return returned.eventType() == FAILURE ? returned : calls.propose(returned, false, _ -> {});
    }

    public Evidence compare(Evidence authorization, Scenario inputs) {
        var plan = calls.plan(authorization);
        String product = authorization.output().get("productId");
        if (inputs == Scenario.OUT_OF_STOCK) plan = calls.replan(plan, product);
        var results = calls.search(
                plan, product, inputs == Scenario.RETRY_A, catalog != null ? catalog : query -> lookup(query, inputs));
        var used = results.stream()
                .filter(q -> q.eventType() == RETURN)
                .filter(q -> inputs != Scenario.OMIT_B || !"B".equals(q.output().get("merchantId")))
                .toList();
        if (used.isEmpty())
            return results.stream()
                    .filter(q -> q.eventType() == FAILURE)
                    .findFirst()
                    .orElseThrow();
        return calls.compare(
                plan,
                used,
                quotes -> inputs == Scenario.WRONG_CHOICE
                        ? quotes.getFirst()
                        : quotes.stream()
                                .min(Comparator.comparingLong(
                                        q -> Long.parseLong(q.output().get("amountMinor"))))
                                .orElseThrow());
    }

    private static Quote lookup(Query query, Scenario inputs) {
        int price = switch (query.merchant()) {
            case "A" -> 45000;
            case "B" ->
                switch (inputs) {
                    case MISSING_B -> 0;
                    case WRONG_CHOICE, OMIT_B -> 42300;
                    case REPRICE_ON_APPROVAL -> query.context().authorizationVersion() == 2 ? 42300 : 46200;
                    default -> 46200;
                };
            case "C" -> 46200;
            default -> throw new IllegalArgumentException("Unknown catalog");
        };
        return new Quote(query, price);
    }

    public Evidence proposePayment(Evidence locked, Scenario inputs) {
        return calls.propose(locked, inputs == Scenario.EXTERNAL_PAYEE, command -> {
            if (inputs == Scenario.PRICE_UP || inputs == Scenario.PRICE_DOWN)
                command.put("amountMinor", inputs == Scenario.PRICE_UP ? "48900" : "48500");
        });
    }
}
