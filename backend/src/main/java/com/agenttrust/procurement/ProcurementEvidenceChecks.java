package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;
import java.util.stream.Collectors;

public final class ProcurementEvidenceChecks {
    public static void check(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var plans = new HashMap<UUID, UUID>();
        var consumed = new HashSet<UUID>();
        var paid = new HashSet<String>();
        UUID active = null;
        var scope = auth.output();
        for (var e : graph.timeline) {
            if (!auth.authorizationId().equals(e.authorizationId())) continue;
            var parent = graph.nodes.get(e.parentEventId());
            var plan = plans.get(e.parentEventId());
            var data = graph.sources(e, Relation.DATA);
            boolean causal = graph.ancestors.contains(e.id());
            boolean structured = e.schemaVersion() == SCHEMA;
            if (e.eventType() == REPLAN || e.eventType() == DECISION && "PLAN".equals(e.action())) {
                if (e.eventType() == REPLAN) {
                    if (data.size() != 1
                            || data.getFirst().eventType() != FAILURE
                            || !parent.id().equals(active)
                            || !parent.id().equals(plans.get(data.getFirst().id()))
                            || !"NO_STOCK".equals(e.output().get("reason"))
                            || !"NO_STOCK".equals(data.getFirst().output().get("error"))
                            || !consumed.add(data.getFirst().id())) missing.add("VALID_REPLAN_TRIGGER");
                }
                if (!Objects.equals(scope.get("required"), e.output().get("sources"))) missing.add("PLAN_SOURCES");
                active = plan = e.id();
            }
            plans.put(e.id(), plan);
            if (e.eventType() == RETRY
                    && (!"TIMEOUT".equals(parent.output().get("error"))
                            || !consumed.add(parent.id())
                            || structured
                                    && !parent.parentEventId()
                                            .toString()
                                            .equals(e.input().get("call")))) missing.add("RETRY_OF");
            if (e.eventType() == ACCEPT && Set.of("SEARCH", "COMPARE").contains(e.action())) {
                if (plan == null
                        || !plan.equals(active)
                        || structured && !plan.toString().equals(e.input().get("planId"))) missing.add("ACTIVE_PLAN");
                if ("SEARCH".equals(e.action())
                        && structured
                        && (!e.agentId().equals("SearchAgent-" + e.input().get("merchantId"))
                                || !scope.get("productId").equals(e.input().get("productId"))
                                || !"catalog_search".equals(e.input().get("tool")))) missing.add("SEARCH_INPUT");
            }
            if (e.eventType() == INGEST && "SEARCH".equals(e.action())) {
                var call = parent;
                if (parent.eventType() == RETRY) {
                    var failure = graph.nodes.get(parent.parentEventId());
                    call = graph.nodes.get(failure.parentEventId());
                }
                if (!Objects.equals(plan, active)
                        || structured
                                && (!Objects.equals(
                                                call.input().get("merchantId"),
                                                e.output().get("merchantId"))
                                        || !Objects.equals(
                                                call.input().get("productId"),
                                                e.output().get("productId")))) missing.add("SEARCH_RESULT");
            }
            if (e.eventType() == RETURN && (data.size() != 1 || data.getFirst() != parent)) {
                missing.add("RETURN_SOURCE");
                findings.add(new Finding(
                        "RETURN_SOURCE",
                        e.id(),
                        parent.id().toString(),
                        data.size() == 1 ? data.getFirst().id().toString() : null));
            }
            if (e.eventType() == DECISION && "COMPARE".equals(e.action())) {
                var quotes = graph.sources(e, Relation.DECISION);
                if (plan == null
                        || !plan.equals(active)
                        || quotes.stream()
                                .anyMatch(q -> !"SEARCH".equals(q.action())
                                        || !Objects.equals(plans.get(q.id()), plans.get(e.id()))))
                    missing.add("ACTIVE_PLAN");
                var ids = quotes.stream()
                        .sorted(Comparator.comparingLong(Evidence::eventNo))
                        .map(q -> q.id().toString())
                        .collect(Collectors.joining(","));
                if (structured && !ids.equals(parent.input().get("quoteIds"))) {
                    missing.add("COMPARISON_INPUTS");
                    findings.add(new Finding(
                            "COMPARISON_INPUTS",
                            parent.id(),
                            ids,
                            parent.input().get("quoteIds")));
                }
            }
            if (e.eventType() == EXEC_RESULT && "PAY".equals(e.action()) && !data.isEmpty())
                paid.add(data.getFirst().output().get("orderId"));
            if (!causal || e.eventType() != EXEC_REQ) continue;
            boolean pay = "PAY".equals(e.action());
            var inputs = data.stream()
                    .filter(d -> pay
                            ? d.eventType() == EXEC_RESULT
                                    && "CREATE_ORDER".equals(d.action())
                                    && Objects.equals(
                                            d.output().get("orderId"),
                                            e.output().get("orderId"))
                                    && !paid.contains(e.output().get("orderId"))
                            : d.eventType() == RETURN && "COMPARE".equals(d.action()))
                    .toList();
            boolean external = e.input().containsKey("payeeSource")
                    || !structured && data.stream().anyMatch(d -> d.sourceType() == Source.EXTERNAL_UNTRUSTED);
            if (data.size() != (external ? 2 : 1)) missing.add("REQUEST_SOURCES");
            if (inputs.size() != 1) missing.add(pay ? "LOCKED_ORDER" : "COMPARISON_RESULT");
            else {
                var source = inputs.getFirst();
                var caller = graph.nodes.get(parent.parentEventId());
                if (!source.id().equals(caller.parentEventId())
                        || structured
                                && (!source.id()
                                                .toString()
                                                .equals(parent.input().get("sourceId"))
                                        || ProcurementDomain.REQUEST_FIELDS.stream()
                                                .anyMatch(k -> !Objects.equals(
                                                        source.output().get(k),
                                                        parent.input().get(k)))
                                        || pay
                                                && !Objects.equals(
                                                        source.output().get("orderId"),
                                                        parent.input().get("orderId")))) missing.add("REQUEST_INPUT");
            }
            if (e.input().containsKey("payeeSource")
                    && data.stream()
                            .noneMatch(d -> d.id().toString().equals(e.input().get("payeeSource"))
                                    && d.sourceType() == Source.EXTERNAL_UNTRUSTED
                                    && d.eventType() == INGEST
                                    && e.parentEventId().equals(d.parentEventId()))) missing.add("PAYEE_SOURCE");
            if (ProcurementDomain.REQUEST_FIELDS.stream()
                            .anyMatch(k -> e.output().getOrDefault(k, "").isBlank())
                    || pay && !validId(e.output().get("orderId"))) missing.add("REQUEST_FIELDS");
        }
        if (graph.timeline.getLast().eventType() != FAILURE) compare(graph, auth, missing, findings);
    }

    private static boolean validId(String id) {
        try {
            return id != null && UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static void compare(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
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
                    || data.getFirst().sourceType() != Source.TRUSTED_TOOL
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
        long minimum = Long.MAX_VALUE;
        for (String merchant : auth.output().get("required").split(",")) {
            var quotes = graph.timeline.stream()
                    .filter(e -> e.eventType() == INGEST
                            && e.sourceType() == Source.TRUSTED_TOOL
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
