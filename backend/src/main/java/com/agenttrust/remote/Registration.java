package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import java.util.*;

/** Compare the caller's declared parameters with independently recovered inputs. */
record Registration(
        EvidenceGraph graph,
        Evidence grant,
        com.agenttrust.domain.ActionDomain domain,
        IntakeProtocol protocol,
        IntakeWriter writer) {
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

    Registered issue(Intent call, long now, Evidence run) {
        var mandate = protocol.mandate(call, run);
        long deadline = Math.min(
                now + ("SEARCH".equals(call.action()) ? 2000 : 30000),
                Math.min(
                        mandate.expiresAt(),
                        java.time.Instant.parse(grant.output().get("expires")).toEpochMilli()));
        check(deadline > now, 410, "EXPIRED");
        String agent = call.callee(), action = call.action();
        boolean modern = Permit.settlement(graph.timeline.getFirst());
        boolean meeting = domain instanceof com.agenttrust.scheduling.SchedulingDomain;
        boolean merchantCall = modern
                && action != null
                && (meeting
                        ? "Calendar".equals(agent) && "EXEC_BOOK".equals(action)
                        : MerchantRegistration.merchant(agent, action));
        check((run.eventType() == PAYMENT_CONFIRM) == "EXEC_PAY".equals(action), 403, "PURPOSE");
        check(
                merchantCall
                        || agent != null
                                && action != null
                                && !action.isBlank()
                                && action.equals(domain.roleAction(agent)),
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
        reference(provided.stream().allMatch(e -> grant.authorizationId().equals(e.authorizationId())));
        var scope = grant.output();
        var expected = new ArrayList<Map<String, String>>();
        var fields = new HashMap<String, String>();
        var parent = grant;
        boolean permitted = action.equals("PLAN")
                || List.of(scope.get("actions").split(",")).contains(action);
        switch (action) {
            case "LOOKUP", "SCHEDULE", "BOOK_MEETING", "EXEC_BOOK" -> {
                reference(meeting && call.retryOf() == null);
                parent = MeetingEvidence.registration(call, grant, provided, fields, expected);
                permitted = "EXEC_BOOK".equals(action)
                        ? domain.checkRequest(parent, scope).isEmpty()
                        : permitted;
                permitted &= expected.equals(args);
            }
            case "PLAN" -> {
                PlanEvidence.validate(graph, grant, provided, fields);
                expected.add(Map.of("required", scope.get("required"), "productId", scope.get("productId")));
            }
            case "SEARCH" -> {
                reference(provided.size() == 1 && plan(provided.getFirst()));
                parent = provided.getFirst();
                String merchant = agent.substring("SearchAgent-".length());
                var query = new HashMap<>(Map.of("merchantId", merchant, "productId", scope.get("productId")));
                if ("OUT_OF_STOCK".equals(mandate.scenario())
                        && merchant.equals("A")
                        && !args.isEmpty()
                        && "true".equals(args.getFirst().get("probe"))) query.put("probe", "true");
                expected.add(query);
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
                    var p = graph.nodes.get(UUID.fromString(start.input().get("planId")));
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
                if ("SIDE_EXPOSURE".equals(mandate.scenario())
                        && !args.isEmpty()
                        && "true".equals(args.getFirst().get("side"))) {
                    var first = new HashMap<>(expected.getFirst());
                    first.put("side", "true");
                    expected.set(0, first);
                }
                fields.put("planId", parent.id().toString());
            }
            case "EXEC_ORDER", "EXEC_PAY" -> {
                reference(provided.size() == 1 && args.size() == 1);
                parent = provided.getFirst();
                permitted = MerchantRegistration.permits(call, parent, run, grant, fields, expected);
            }
            case "CREATE_ORDER", "PAY" -> {
                if (modern && action.equals("PAY") && !"ATTEMPT_PAY".equals(mandate.scenario())) {
                    reference(provided.size() == 1
                            && provided.getFirst().eventType() == EXEC_RESULT
                            && "CREATE_ORDER".equals(provided.getFirst().action()));
                    parent = provided.getFirst();
                    var locked = new TreeMap<String, String>();
                    for (var key : domain.requestFields())
                        locked.put(key, parent.output().get(key));
                    locked.put("orderId", parent.output().get("orderId"));
                    expected.add(locked);
                    fields.putAll(locked);
                    fields.put("sourceId", parent.id().toString());
                    break;
                }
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
        if (action.equals("SEARCH") || merchantCall || "PAY".equals(action)) permitted &= !drift;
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
            var trigger = graph.nodes.get(call.retryOf());
            var prior = com.agenttrust.procurement.SearchRetry.original(graph, trigger, now);
            reference("SEARCH".equals(action)
                    && permitted
                    && prior != null
                    && "true".equals(prior.input().get("inScope"))
                    && prior.agentId().equals(agent)
                    && digest.equals(prior.input().get("requestDigest"))
                    && fields.get("provided").equals(prior.input().get("provided"))
                    && graph.timeline.stream()
                            .noneMatch(e -> e.eventType() == RETRY
                                    && prior.delegationId().equals(e.delegationId())));
            fields.put("call", prior.id().toString());
            event = start = writer.step(
                    RETRY, trigger, fields, Map.of(), TRUSTED_PLATFORM, new Ref(Evidence.Relation.RETRY_OF, trigger));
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

    static boolean orderInScope(Map<String, String> scope, List<Map<String, String>> args) {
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
