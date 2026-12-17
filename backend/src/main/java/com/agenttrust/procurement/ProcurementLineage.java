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
        if (authorization.output().containsKey("maximumBudget")) {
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
                        var inputs = List.of(
                                origin(upstream, "priceMinor"),
                                origin(upstream, "shippingMinor"),
                                origin(upstream, "discountMinor"));
                        boolean matches = Long.toString(total(upstream)).equals(actual);
                        result.add(new Lineage(
                                e.id(),
                                field,
                                actual,
                                inputs,
                                "PRICE_PLUS_SHIPPING_MINUS_DISCOUNT",
                                matches ? Verification.VERIFIED : Verification.MISMATCH));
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

    static long total(Evidence quote) {
        var data = quote.output();
        return Math.subtractExact(
                Math.addExact(Long.parseLong(data.get("priceMinor")), Long.parseLong(data.get("shippingMinor"))),
                Long.parseLong(data.get("discountMinor")));
    }
}
