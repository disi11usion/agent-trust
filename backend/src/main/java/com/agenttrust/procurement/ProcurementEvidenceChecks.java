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
        var target = graph.timeline.getLast();
        for (var e : graph.timeline) {
            if (!auth.authorizationId().equals(e.authorizationId())) continue;
            var parent = graph.nodes.get(e.parentEventId());
            var plan = plans.get(e.parentEventId());
            var data = graph.sources(e, Relation.DATA);
            boolean causal = graph.ancestors.contains(e.id());
            // An external ACK or RUN_END may follow the actual request or failure.
            if (causal && e.schemaVersion() == EXTERNAL) target = e;
            boolean structured = e.schemaVersion() >= SCHEMA;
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
                    && (!validRetry(graph, e, parent)
                            || !consumed.add(parent.id())
                            || e.schemaVersion() == SCHEMA
                                    && !parent.parentEventId()
                                            .toString()
                                            .equals(e.input().get("call")))) missing.add("RETRY_OF");
            if ((e.eventType() == ACCEPT || e.schemaVersion() == EXTERNAL && e.eventType() == RETRY)
                    && Set.of("SEARCH", "COMPARE").contains(e.action())) {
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
                if (parent.eventType() == RETRY && e.schemaVersion() != EXTERNAL) {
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
                // External calls carry signed sets. Parallel arrival does not impose a quote order.
                String offered = parent.input().get("quoteIds");
                if (e.schemaVersion() == EXTERNAL) {
                    var registration = graph.nodes.get(parent.parentEventId());
                    offered = graph.sources(registration, Relation.DATA).stream()
                            .sorted(Comparator.comparingLong(Evidence::eventNo))
                            .map(q -> q.id().toString())
                            .collect(Collectors.joining(","));
                }
                if (structured && !ids.equals(offered)) {
                    missing.add("COMPARISON_INPUTS");
                    findings.add(new Finding("COMPARISON_INPUTS", parent.id(), ids, offered));
                }
            }
            if (e.eventType() == EXEC_RESULT && "PAY".equals(e.action()) && !data.isEmpty())
                paid.add(data.getFirst().output().get("orderId"));
            if (!causal || e.eventType() != EXEC_REQ) continue;
            checkRequest(graph, e, parent, data, structured, paid, missing);
        }
        if (target.eventType() != FAILURE) QuoteComparison.check(graph, auth, missing, findings);
    }

    private static boolean validRetry(EvidenceGraph graph, Evidence retry, Evidence failure) {
        var error = failure.output().get("error");
        var rules = graph.timeline.getFirst().output().get("rulesVersion");
        if (retry.schemaVersion() == EXTERNAL)
            return ProcurementDomain.EXTERNAL_RULES.equals(rules) && SearchRetry.valid(graph, retry, failure);
        if (!"procurement-rules-2".equals(rules)
                && !"procurement-rules-3".equals(rules)
                && !"procurement-rules-4".equals(rules)
                && !"procurement-rules-5".equals(rules)) return "TIMEOUT".equals(error);
        var start = graph.nodes.get(failure.parentEventId());
        return start != null
                && start.eventType() == ACCEPT
                && "SEARCH".equals(start.action())
                && ("TIMEOUT".equals(error) || "RESULT_UNKNOWN".equals(error))
                && start.input().containsKey("requestDigest")
                && com.agenttrust.evidence.ToolScope.digest(start.action(), start.input())
                        .equals(start.input().get("requestDigest"))
                && start.input().get("requestDigest").equals(retry.input().get("requestDigest"))
                && start.input()
                        .get("requestDigest")
                        .equals(com.agenttrust.evidence.ToolScope.digest(retry.action(), retry.input()));
    }

    private static void checkRequest(
            EvidenceGraph graph,
            Evidence e,
            Evidence parent,
            List<Evidence> data,
            boolean structured,
            Set<String> paid,
            List<String> missing) {
        // An execution request must consume the exact upstream resource, even if other values match.
        boolean pay = "PAY".equals(e.action());
        var inputs = data.stream()
                .filter(d -> pay
                        ? d.eventType() == EXEC_RESULT
                                && "CREATE_ORDER".equals(d.action())
                                && Objects.equals(
                                        d.output().get("orderId"), e.output().get("orderId"))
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
                            && (!source.id().toString().equals(parent.input().get("sourceId"))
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

    private static boolean validId(String id) {
        try {
            return id != null && UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }
}
