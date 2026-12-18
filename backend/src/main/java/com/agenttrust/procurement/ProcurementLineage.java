package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.ParameterLineage.copy;
import static com.agenttrust.trace.ParameterLineage.origin;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

/** Procurement lineage rules: copied request fields, the payable amount formula and the payee source. */
final class ProcurementLineage {
    private ProcurementLineage() {}

    static List<Lineage> recover(EvidenceGraph graph, Evidence authorization, Evidence request) {
        var result = new ArrayList<Lineage>();
        if (request.eventType() == EXEC_REQ && authorization.output().containsKey("maximumBudget")) {
            result.add(copy(
                    request,
                    "maximumBudget",
                    authorization,
                    "maximumBudget",
                    authorization.output().get("maximumBudget")));
        }
        for (Evidence e : graph.timeline) {
            if (!graph.ancestors.contains(e.id())
                    || !Set.of(RETURN, DECISION, EXEC_REQ, EXEC_RESULT).contains(e.eventType())
                    || "PLAN".equals(e.action())) continue;
            List<Evidence> data = graph.sources(e, Relation.DATA);
            if (e.eventType() == EXEC_REQ && "PAY".equals(e.action())) {
                var locks =
                        data.stream().filter(d -> d.eventType() == EXEC_RESULT).toList();
                result.add(copy(
                        e,
                        "orderId",
                        locks.size() == 1 ? locks.getFirst() : null,
                        "orderId",
                        e.output().get("orderId")));
            }
            for (String field : ProcurementDomain.REQUEST_FIELDS) {
                var applicable = data.stream()
                        .filter(d -> d.output().containsKey(field)
                                || (d.eventType() == INGEST && d.sourceType() == Source.TRUSTED_TOOL))
                        .toList();
                Evidence upstream = applicable.size() == 1 ? applicable.getFirst() : null;
                if (field.equals("payee") && applicable.size() > 1) {
                    upstream = applicable.stream()
                            .filter(d -> d.sourceType() == Source.EXTERNAL_UNTRUSTED)
                            .filter(d -> e.schemaVersion() == 1
                                    || d.id().toString().equals(e.input().get("payeeSource")))
                            .filter(d -> Objects.equals(d.parentEventId(), e.parentEventId()))
                            .findFirst()
                            .orElse(null);
                }
                String actual = e.output().get(field);
                if (upstream != null
                        && upstream.eventType() == INGEST
                        && upstream.sourceType() == Source.TRUSTED_TOOL) {
                    if (field.equals("amountMinor")) {
                        var inputs = new ArrayList<Origin>();
                        for (String name : List.of("priceMinor", "shippingMinor", "discountMinor"))
                            if (upstream.output().containsKey(name)) inputs.add(origin(upstream, name));
                        var computed = verifiedTotal(upstream);
                        result.add(new Lineage(
                                e.id(),
                                field,
                                actual,
                                List.copyOf(inputs),
                                "PRICE_PLUS_SHIPPING_MINUS_DISCOUNT",
                                computed.isEmpty()
                                        ? Verification.UNVERIFIED
                                        : Long.toString(computed.getAsLong()).equals(actual)
                                                ? Verification.VERIFIED
                                                : Verification.MISMATCH));
                        continue;
                    }
                    if (field.equals("payee")) {
                        result.add(copy(e, field, upstream, "merchantId", actual));
                        continue;
                    }
                }
                result.add(copy(e, field, upstream, field, actual));
            }
        }
        return List.copyOf(result);
    }

    static OptionalLong verifiedTotal(Evidence quote) {
        try {
            long value = total(quote);
            return value > 0 ? OptionalLong.of(value) : OptionalLong.empty();
        } catch (NumberFormatException | ArithmeticException invalid) {
            return OptionalLong.empty();
        }
    }

    static long total(Evidence quote) {
        var data = quote.output();
        long price = Long.parseLong(data.get("priceMinor"));
        long shipping = Long.parseLong(data.get("shippingMinor"));
        long discount = Long.parseLong(data.get("discountMinor"));
        if (price <= 0 || shipping < 0 || discount < 0) throw new ArithmeticException("Invalid quote");
        return Math.subtractExact(Math.addExact(price, shipping), discount);
    }
}
