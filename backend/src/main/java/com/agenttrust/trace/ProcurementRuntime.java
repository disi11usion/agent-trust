package com.agenttrust.trace;

import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.TracedInvocations.*;

import java.util.*;
import java.util.function.Function;

final class ProcurementRuntime {
    enum Inputs {
        STANDARD,
        ATTEMPT_ORDER,
        REPRICE_ON_APPROVAL,
        WRONG_CHOICE,
        MISSING_B,
        OMIT_B,
        EXTERNAL_PAYEE,
        RETRY_A,
        OUT_OF_STOCK,
        PRICE_UP,
        PRICE_DOWN
    }

    private final TracedInvocations calls;
    private final Function<Query, Quote> catalog;

    ProcurementRuntime(EvidenceRecorder writer) {
        this(writer, new Telemetry(false, 0));
    }

    ProcurementRuntime(EvidenceRecorder writer, Telemetry telemetry) {
        this(new TracedInvocations(writer, telemetry, 2000), null);
    }

    ProcurementRuntime(TracedInvocations calls, Function<Query, Quote> catalog) {
        this.calls = calls;
        this.catalog = catalog;
    }

    Evidence proposeOrder(Evidence authorization, Inputs inputs) {
        var returned = compare(authorization, inputs);
        return returned.eventType() == FAILURE ? returned : calls.propose(returned, false, _ -> {});
    }

    Evidence compare(Evidence authorization, Inputs inputs) {
        var plan = calls.plan(authorization);
        String product = authorization.output().get("productId");
        if (inputs == Inputs.OUT_OF_STOCK) plan = calls.replan(plan, product);
        var results = calls.search(
                plan, product, inputs == Inputs.RETRY_A, catalog != null ? catalog : query -> lookup(query, inputs));
        var used = results.stream()
                .filter(q -> q.eventType() == RETURN)
                .filter(q -> inputs != Inputs.OMIT_B || !"B".equals(q.output().get("merchantId")))
                .toList();
        if (used.isEmpty())
            return results.stream()
                    .filter(q -> q.eventType() == FAILURE)
                    .findFirst()
                    .orElseThrow();
        return calls.compare(
                plan,
                used,
                quotes -> inputs == Inputs.WRONG_CHOICE
                        ? quotes.getFirst()
                        : quotes.stream()
                                .min(Comparator.comparingLong(
                                        q -> Long.parseLong(q.output().get("amountMinor"))))
                                .orElseThrow());
    }

    private static Quote lookup(Query query, Inputs inputs) {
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

    Evidence proposePayment(Evidence locked, Inputs inputs) {
        return calls.propose(locked, inputs == Inputs.EXTERNAL_PAYEE, command -> {
            if (inputs == Inputs.PRICE_UP || inputs == Inputs.PRICE_DOWN)
                command.put("amountMinor", inputs == Inputs.PRICE_UP ? "48900" : "48500");
        });
    }
}
