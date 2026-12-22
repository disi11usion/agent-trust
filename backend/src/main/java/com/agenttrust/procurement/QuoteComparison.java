package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

/** Check the selected price against the required offers, including unused branches. */
final class QuoteComparison {
    private QuoteComparison() {}

    static boolean accepted(Evidence quote) {
        return quote.sourceType() == Source.TRUSTED_TOOL
                || quote.sourceType() == Source.AGENT_GENERATED
                        && "SEARCH".equals(quote.action())
                        && quote.input().containsKey("envelopeDigest");
    }

    static void check(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var comparisons = graph.timeline.stream()
                .filter(e -> graph.ancestors.contains(e.id())
                        && e.eventType() == DECISION
                        && e.action().equals("COMPARE"))
                .toList();
        if (comparisons.size() != 1) {
            missing.add("COMPARISON");
            return;
        }
        var comparison = comparisons.getFirst();
        var used = graph.sources(comparison, Relation.DECISION);
        var selected = graph.sources(comparison, Relation.DATA);
        if (selected.size() != 1 || !used.containsAll(selected)) missing.add("SELECTED_INPUT");
        var referencedQuotes = new HashSet<UUID>();
        var merchants = new HashSet<String>();
        for (var returned : used) {
            var data = graph.sources(returned, Relation.DATA);
            if (returned.eventType() != RETURN
                    || data.size() != 1
                    || data.getFirst().eventType() != INGEST
                    || !accepted(data.getFirst())
                    || !returned.agentId()
                            .equals("SearchAgent-" + data.getFirst().output().get("merchantId"))
                    || !returned.agentId().equals(data.getFirst().agentId())
                    || !returned.output()
                            .entrySet()
                            .containsAll(data.getFirst().output().entrySet())
                    || !List.of(auth.output().get("required").split(","))
                            .contains(returned.output().get("merchantId"))) {
                missing.add("QUOTE_SOURCE");
            } else {
                if (!referencedQuotes.add(data.getFirst().id())
                        || !merchants.add(returned.output().get("merchantId"))) {
                    missing.add("DUPLICATE_QUOTE");
                    findings.add(new Finding(
                            "DUPLICATE_QUOTE",
                            comparison.id(),
                            "1",
                            returned.output().get("merchantId")));
                }
            }
        }
        // An absent offer and an available offer omitted from the decision are distinct gaps.
        long minimum = Long.MAX_VALUE;
        for (String merchant : auth.output().get("required").split(",")) {
            var quotes = graph.timeline.stream()
                    .filter(e -> e.eventType() == INGEST
                            && accepted(e)
                            && e.agentId().equals("SearchAgent-" + merchant)
                            && merchant.equals(e.output().get("merchantId"))
                            && auth.authorizationId().equals(e.authorizationId())
                            && List.of("productId", "currency", "quantity").stream()
                                    .allMatch(field -> auth.output()
                                            .get(field)
                                            .equals(e.output().get(field))))
                    .toList();
            if (quotes.isEmpty()) missing.add("QUOTE:" + merchant);
            for (var quote : quotes) {
                if (!referencedQuotes.contains(quote.id())) {
                    missing.add("DECISION_INPUT:" + merchant);
                    findings.add(new Finding(
                            "OMITTED_QUOTE",
                            comparison.id(),
                            quote.id().toString(),
                            null,
                            "merchantId",
                            "amountMinor",
                            "payee"));
                } else {
                    var total = ProcurementLineage.verifiedTotal(quote);
                    if (total.isEmpty()) {
                        missing.add("QUOTE_OPERANDS:" + merchant);
                        findings.add(new Finding(
                                "INVALID_QUOTE",
                                quote.id(),
                                "priceMinor,shippingMinor,discountMinor",
                                String.join(",", new TreeSet<>(quote.output().keySet())),
                                "amountMinor"));
                    } else minimum = Math.min(minimum, total.getAsLong());
                }
            }
        }
        if (minimum != Long.MAX_VALUE
                && !Long.toString(minimum).equals(comparison.output().get("amountMinor"))) {
            findings.add(new Finding(
                    "NOT_LOWEST",
                    comparison.id(),
                    Long.toString(minimum),
                    comparison.output().get("amountMinor"),
                    "merchantId",
                    "amountMinor",
                    "payee"));
        }
    }
}
