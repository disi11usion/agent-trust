package com.agenttrust.trace;

import java.util.*;

import static com.agenttrust.trace.Evidence.*;
import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.Evidence.Relation.DATA;
import static com.agenttrust.trace.Evidence.Relation.RETRY_OF;
import static com.agenttrust.trace.PrefixAnalysis.Status.*;

record PrefixAnalysis(List<Step> steps, Integer firstErrorDepth, Step firstInvalid, Step firstUnauthorized,
                      List<Recovery> recoveries) {
    enum Status { VALID, INVALID, UNKNOWN, NOT_APPLICABLE }
    record Step(int stepIndex, UUID eventId, long eventNo, String agentId, String operation,
                int authorizationVersion, Status structuralStatus, Status executionStatus,
                Status authorizationStatus, List<String> requiredDependencies, List<String> missingDependencies,
                List<String> reasonCodes, List<UUID> evidenceReferences) {}
    record Recovery(UUID failure, UUID response, UUID result, List<String> facts) {}

    static PrefixAnalysis analyze(EvidenceGraph graph, List<TraceReport.Finding> findings) {
        var reasons = new HashMap<UUID,List<String>>();
        for (var finding : findings) {
            if (finding.eventId()!=null) reasons.computeIfAbsent(finding.eventId(),_ -> new ArrayList<>()).add(finding.code());
        }
        var steps = new ArrayList<Step>();
        var failures = new LinkedHashMap<UUID,Recovery>();
        var plans = new HashMap<UUID,UUID>();
        var triggers = new HashMap<UUID,UUID>();
        var consumed = new HashSet<UUID>();
        var closed = new HashSet<UUID>();
        var paid = new HashSet<String>();
        var delegations = new HashMap<UUID,UUID>();
        var deniedComparisons = new HashSet<UUID>();
        var invalid = new HashSet<UUID>();
        Step first = null, unauthorized = null;
        Evidence auth = null;
        UUID activePlan = null;
        for (var event : graph.timeline) {
            var type = event.eventType();
            var id = event.id();
            var action = event.action();
            var values = event.output();
            if (type==AUTHORIZE) {
                auth = event;
                activePlan = null;
            }
            if (type==DELEGATE) delegations.put(event.delegationId(),id);
            if (type==REVOKE) closed.add(event.authorizationId());
            if (type==EXEC_RESULT && action.equals("PAY")) {
                var req = graph.sources(event,DATA);
                if (req.size()==1) paid.add(req.getFirst().output().get("orderId"));
            }
            // Carry plan identity along invocation edges only, never across parallel siblings.
            UUID plan = plans.get(event.parentEventId());
            if (type==DECISION && action.equals("PLAN") || type==REPLAN) activePlan = id;
            plans.put(id,type==REPLAN || type==DECISION && action.equals("PLAN") ? id : plan);
            if (!(type==DECISION || type==REPLAN || type==FAILURE || type==EXEC_REQ
                    || type==RETURN && action.equals("SEARCH"))) continue;
            var reasonsHere = new ArrayList<>(reasons.getOrDefault(id,List.of()));
            var required = new ArrayList<String>();
            var missing = new ArrayList<String>();
            var refs = new LinkedHashSet<UUID>();
            graph.dependencies(id).forEach(edge -> refs.add(edge.upstreamId()));
            var data = graph.sources(event,DATA);
            var parent = graph.nodes.get(event.parentEventId());
            boolean schema = true;
            boolean allowed = !closed.contains(event.authorizationId())
                    && event.occurredAt().isBefore(java.time.Instant.parse(auth.output().get("expires")));
            boolean unknown = false;
            boolean pending = false;
            var scope = auth.output();
            if (!allowed) reasonsHere.add("STALE_AUTHORIZATION");
            var delegation = delegations.get(event.delegationId());
            if (delegation!=null) {
                refs.add(delegation);
                if (reasons.getOrDefault(delegation,List.of()).contains("INVALID_DELEGATION")) {
                    allowed=false;
                    reasonsHere.add("INVALID_DELEGATION");
                }
            }
            if (action.equals("PLAN")) {
                schema = values.containsKey("sources");
                allowed &= Objects.equals(values.get("sources"),scope.get("required"));
                if (type==REPLAN) {
                    required.add("FAILURE");
                    if (data.isEmpty()) {
                        unknown = true;
                        reasonsHere.add("INSUFFICIENT_EVIDENCE");
                    } else if (data.size()!=1 || data.getFirst().eventType()!=FAILURE
                            || !Objects.equals(plans.get(data.getFirst().id()),parent.id())
                            || !"NO_STOCK".equals(values.get("reason"))
                            || !values.get("reason").equals(data.getFirst().output().get("error"))
                            || !consumed.add(data.getFirst().id()) || !allowed) {
                        missing.add("VALID_REPLAN_TRIGGER");
                        reasonsHere.add("INVALID_REPLAN");
                    } else triggers.put(id,data.getFirst().id());
                }
            } else if (action.equals("SEARCH")) {
                required.add("ACTIVE_PLAN");
                if (plan==null || !plan.equals(activePlan)) missing.add("ACTIVE_PLAN");
                allowed &= Arrays.stream(scope.get("required").split(","))
                        .anyMatch(m -> event.agentId().equals("SearchAgent-"+m));
                var call = type==FAILURE ? parent : graph.nodes.get(parent.parentEventId());
                if (type==FAILURE) {
                    schema = values.containsKey("error");
                    reasonsHere.add("TOOL_FAILURE");
                    failures.put(id,new Recovery(id,null,null,List.of("TOOL_FAILURE","UNRESOLVED_FAILURE")));
                } else {
                    required.add("TRUSTED_QUOTE");
                    schema = validCandidate(values);
                    if (data.size()!=1 || data.getFirst()!=parent || parent.sourceType()!=Source.TRUSTED_TOOL
                            || !event.agentId().equals("SearchAgent-"+values.get("merchantId"))
                            || !validQuote(parent,values)) missing.add("TRUSTED_QUOTE");
                }
                if (call.eventType()==RETRY) {
                    var failure = graph.nodes.get(call.parentEventId());
                    refs.add(call.id());
                    refs.add(failure.id());
                    required.add("RETRY_OF");
                    if (!"TIMEOUT".equals(failure.output().get("error")) || !consumed.add(failure.id())
                            || !graph.sources(call,RETRY_OF).equals(List.of(failure))) missing.add("RETRY_OF");
                    else if (type==RETURN && schema && allowed && missing.isEmpty())
                        failures.put(failure.id(),new Recovery(failure.id(),call.id(),id,List.of("TOOL_FAILURE","RECOVERED_FAILURE")));
                }
            } else if (action.equals("COMPARE")) {
                schema = validCandidate(values);
                var quotes = graph.sources(event,Relation.DECISION);
                required.add("SELECTED_QUOTE");
                if (quotes.isEmpty() || data.size()!=1 || !quotes.contains(data.getFirst())
                        || !Objects.equals(plan,activePlan) || quotes.stream().anyMatch(q -> q.eventType()!=RETURN
                        || !"SEARCH".equals(q.action()) || !Objects.equals(plans.get(q.id()),plan)
                        || invalid.contains(q.id()))) missing.add("SELECTED_QUOTE");
                UUID trigger = triggers.get(plan);
                if (trigger!=null && missing.isEmpty() && schema && reasonsHere.isEmpty()
                        && quotes.stream().map(q -> q.output().get("merchantId")).collect(java.util.stream.Collectors.toSet())
                        .equals(Set.of(scope.get("required").split(",")))) {
                    failures.put(trigger,new Recovery(trigger,plan,id,List.of("TOOL_FAILURE","VALID_REPLAN","RECOVERED_FAILURE")));
                }
            } else if (type==EXEC_REQ) {
                schema = validCandidate(values);
                boolean pay = action.equals("PAY");
                var dependency = pay ? "LOCKED_ORDER" : "COMPARISON_RESULT";
                required.add(dependency);
                if (pay) schema &= validId(values.get("orderId"));
                var sources = data.stream().filter(d -> pay ? d.eventType()==EXEC_RESULT && d.action().equals("CREATE_ORDER")
                        && Objects.equals(d.output().get("orderId"),values.get("orderId")) && !paid.contains(values.get("orderId"))
                        : d.eventType()==RETURN && d.action().equals("COMPARE") && !invalid.contains(d.parentEventId())).toList();
                if (sources.size()!=1) missing.add(dependency);
                else if (!pay && deniedComparisons.contains(sources.getFirst().parentEventId())) {
                    allowed=false;
                    reasonsHere.add("INVALID_COMPARISON");
                }
                pending = "UNRESOLVED".equals(scope.get("intentType")) && action.equals("CREATE_ORDER");
                allowed &= pending || List.of(scope.get("actions").split(",")).contains(action);
            } else schema = false;
            if (!schema) reasonsHere.add("INVALID_SCHEMA");
            if (!missing.isEmpty()) reasonsHere.add("INVALID_DATA_DEPENDENCY");
            if (!schema || !missing.isEmpty()) invalid.add(id);
            if (reasonsHere.stream().anyMatch(code -> code.startsWith("MISMATCH_") || Set.of("BUDGET","PAYEE_CHANGED",
                    "NOT_AUTHORIZED","APPROVED_PARAMETERS_CHANGED","NOT_LOWEST","OMITTED_QUOTE").contains(code))) allowed=false;
            if (!allowed) {
                if ("COMPARE".equals(action)) deniedComparisons.add(id);
                reasonsHere.add("AUTHORIZATION_VIOLATION");
            }
            var step = new Step(steps.size()+1,id,event.eventNo(),event.agentId(),type==REPLAN ? "REPLAN" : action,
                    event.authorizationVersion(),schema ? VALID : INVALID,!missing.isEmpty() ? INVALID : unknown ? UNKNOWN : VALID,
                    !allowed ? INVALID : pending ? UNKNOWN : VALID,List.copyOf(required),List.copyOf(missing),
                    List.copyOf(reasonsHere),List.copyOf(refs));
            steps.add(step);
            if (first==null && invalid.contains(id)) first=step;
            if (unauthorized==null && !allowed) unauthorized=step;
        }
        Integer depth = first==null ? steps.size()+1 : first.stepIndex();
        for (var step : steps) if (step.stepIndex()<depth && step.executionStatus()==UNKNOWN) {
            depth=null;
            break;
        }
        return new PrefixAnalysis(List.copyOf(steps),steps.isEmpty() ? null : depth,first,unauthorized,List.copyOf(failures.values()));
    }

    private static boolean validId(String id) {
        try { return id!=null && UUID.fromString(id).toString().equals(id); }
        catch (IllegalArgumentException malformed) { return false; }
    }

    private static boolean validCandidate(Map<String,String> fields) {
        return ParameterLineage.FIELDS.stream().allMatch(k -> fields.containsKey(k) && !fields.get(k).isBlank())
                && fields.get("amountMinor").matches("[1-9][0-9]{0,17}") && fields.get("quantity").matches("[1-9][0-9]{0,8}");
    }

    private static boolean validQuote(Evidence quote, Map<String,String> returned) {
        try {
            return Long.toString(ParameterLineage.total(quote)).equals(returned.get("amountMinor"))
                    && returned.entrySet().containsAll(quote.output().entrySet());
        } catch (NumberFormatException | ArithmeticException invalid) { return false; }
    }
}
