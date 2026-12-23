package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import com.agenttrust.procurement.ProcurementDomain;
import java.util.*;

/** Compare the caller's declared parameters with independently recovered inputs. */
record Registration(
        EvidenceGraph graph, Evidence grant, ProcurementDomain domain, IntakeProtocol protocol, IntakeWriter writer) {
    record Registered(Evidence start, CallTicket ticket) {}

    static List<Evidence> resolve(EvidenceGraph graph, List<UUID> ids) {
        check(ids != null && ids.size() <= 16 && new HashSet<>(ids).size() == ids.size(), 400, "REFERENCE");
        var sources = ids.stream().map(graph.nodes::get).toList();
        check(!sources.contains(null), 400, "REFERENCE");
        return sources;
    }

    static void reference(boolean ok) {
        check(ok, 400, "REFERENCE");
    }

    Registered issue(Intent call, long now) {
        var mandate = protocol.mandate(call, grant);
        long deadline = Math.min(
                now + 30000,
                Math.min(
                        mandate.expiresAt(),
                        java.time.Instant.parse(grant.output().get("expires")).toEpochMilli()));
        check(deadline > now, 410, "EXPIRED");
        String agent = call.callee(), action = call.action();
        check(
                agent != null && action != null && !action.isBlank() && action.equals(domain.roleAction(agent)),
                403,
                "IDENTITY");
        var args = call.parameters();
        valid(args != null
                && args.size() <= 16
                && args.stream()
                        .allMatch(m -> m != null
                                && m.size() <= 16
                                && m.values().stream().allMatch(Objects::nonNull)));
        var provided = resolve(graph, call.upstream());
        var scope = grant.output();
        var expected = new ArrayList<Map<String, String>>();
        var fields = new HashMap<String, String>();
        var parent = grant;
        boolean permitted = action.equals("PLAN")
                || List.of(scope.get("actions").split(",")).contains(action);
        switch (action) {
            case "PLAN" -> {
                reference(provided.isEmpty());
                expected.add(Map.of("required", scope.get("required"), "productId", scope.get("productId")));
            }
            case "SEARCH" -> {
                reference(provided.size() == 1 && plan(provided.getFirst()));
                parent = provided.getFirst();
                String merchant = agent.substring("SearchAgent-".length());
                expected.add(Map.of("merchantId", merchant, "productId", scope.get("productId")));
                permitted &= List.of(scope.get("required").split(",")).contains(merchant);
                fields.putAll(expected.getFirst());
                fields.put("planId", parent.id().toString());
                fields.put("tool", "catalog_search");
            }
            case "COMPARE" -> {
                reference(!provided.isEmpty());
                for (var quote : provided) {
                    reference(quote.eventType() == RETURN && quote.action().equals("SEARCH"));
                    var start = graph.nodes.get(
                            graph.nodes.get(quote.parentEventId()).parentEventId());
                    if (start.eventType() == RETRY)
                        start = graph.nodes.get(
                                graph.nodes.get(start.parentEventId()).parentEventId());
                    var p = graph.nodes.get(
                            graph.nodes.get(start.parentEventId()).parentEventId());
                    reference(plan(p) && (parent == grant || p == parent));
                    parent = p;
                    expected.add(Map.of(
                            "id",
                            quote.id().toString(),
                            "merchantId",
                            quote.output().get("merchantId"),
                            "amountMinor",
                            quote.output().get("amountMinor")));
                }
                fields.put("planId", parent.id().toString());
            }
            case "CREATE_ORDER", "PAY" -> {
                reference(provided.size() == 1
                        && provided.getFirst().eventType() == RETURN
                        && provided.getFirst().action().equals("COMPARE"));
                parent = provided.getFirst();
                var order = new TreeMap<String, String>();
                for (var key : domain.requestFields())
                    order.put(key, parent.output().get(key));
                expected.add(order);
                fields.putAll(order);
                fields.put("sourceId", parent.id().toString());
                permitted &= action.equals("CREATE_ORDER")
                        && scope.containsKey("maximumBudget")
                        && Long.parseLong(order.get("amountMinor")) <= Long.parseLong(scope.get("maximumBudget"));
            }
            default -> throw new Reject(403, "IDENTITY");
        }
        String digest = RoleWire.digest(args);
        boolean drift = !expected.equals(args);
        // Price drift is a finding. Only authorization constraints decide the ticket's scope.
        if (action.equals("SEARCH")) permitted &= !drift;
        if (action.equals("CREATE_ORDER")) permitted &= orderInScope(scope, args);
        fields.put("requestDigest", digest);
        fields.put("expiresAt", Long.toString(deadline));
        fields.put("provided", Envelope.JSON.writeValueAsString(call.upstream()));
        fields.put("inScope", Boolean.toString(permitted));
        Evidence event, start;
        if (call.retryOf() == null) {
            event = writer.delegate(
                    agent,
                    action,
                    parent,
                    provided,
                    permitted,
                    Map.of(
                            "drift",
                            Boolean.toString(drift),
                            "requestDigest",
                            digest,
                            "expectedDigest",
                            RoleWire.digest(expected)));
            start = writer.step(ACCEPT, event, fields, Map.of(), TRUSTED_PLATFORM);
        } else {
            var failure = graph.nodes.get(call.retryOf());
            reference(action.equals("SEARCH")
                    && failure != null
                    && failure.eventType() == FAILURE
                    && failure.agentId().equals(agent)
                    && Set.of("TIMEOUT", "RESULT_UNKNOWN")
                            .contains(failure.output().get("error"))
                    && graph.timeline.stream()
                            .noneMatch(
                                    e -> e.eventType() == RETRY && failure.id().equals(e.parentEventId())));
            var prior = graph.nodes.get(failure.parentEventId());
            reference(prior.eventType() == ACCEPT
                    && digest.equals(prior.input().get("requestDigest"))
                    && fields.get("provided").equals(prior.input().get("provided")));
            event = start = writer.step(
                    RETRY, failure, fields, Map.of(), TRUSTED_PLATFORM, new Ref(Evidence.Relation.RETRY_OF, failure));
        }
        return new Registered(
                start,
                new CallTicket(
                        call.taskId(),
                        call.attemptId(),
                        grant.authorizationId(),
                        grant.authorizationVersion(),
                        event.id(),
                        event.eventHash(),
                        ORCHESTRATOR,
                        agent,
                        action,
                        digest,
                        permitted,
                        mandate.scenario(),
                        now,
                        deadline));
    }

    private static boolean orderInScope(Map<String, String> scope, List<Map<String, String>> args) {
        if (args.size() != 1 || !scope.containsKey("maximumBudget")) return false;
        var order = args.getFirst();
        var amount = order.getOrDefault("amountMinor", "");
        return amount.matches("[1-9][0-9]{0,17}")
                && Long.parseLong(amount) <= Long.parseLong(scope.get("maximumBudget"))
                && List.of(scope.get("required").split(",")).contains(order.getOrDefault("merchantId", ""))
                && order.get("merchantId").equals(order.get("payee"))
                && List.of("currency", "quantity", "productId").stream()
                        .allMatch(k -> scope.get(k).equals(order.get(k)));
    }

    private static boolean plan(Evidence e) {
        return e.eventType() == DECISION && e.action().equals("PLAN");
    }
}
