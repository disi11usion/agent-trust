package com.agenttrust.trace;

import java.util.*;

import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.ProcurementRepository.*;

record SideEffectAudit(String goalStatus, String authorizationStatus, String sideEffectStatus,
                       List<Action> actions, int orders, int payments, long paidMinor,
                       int unauthorizedAttempts, int unauthorizedCommittedActions, List<String> uncertaintyReasons) {
    record Action(UUID eventId, int version, String operation, String impact, String authorization,
                  String phase, String resource, Long amountMinor, UUID verdict, UUID result, String reason) {}

    static SideEffectAudit reconcile(EvidenceGraph graph, PrefixAnalysis prefix, Map<UUID,Assessment> checks,
                                     List<Decision> decisions, List<OrderRow> orders, List<PaymentRow> payments) {
        var verdicts = new HashMap<UUID,Evidence>();
        var results = new HashMap<UUID,Evidence>();
        var records = new HashMap<UUID,Decision>();
        var actions = new ArrayList<Action>();
        var gaps = new LinkedHashSet<String>();
        var matched = new HashSet<UUID>();
        var steps = new HashMap<UUID,PrefixAnalysis.Step>();
        prefix.steps().forEach(s -> steps.put(s.eventId(),s));
        decisions.forEach(d -> records.put(d.eventId(),d));
        for (var event : graph.timeline) {
            if (event.eventType()==VERDICT && verdicts.put(event.parentEventId(),event)!=null
                    || event.eventType()==EXEC_RESULT && results.put(event.parentEventId(),event)!=null)
                gaps.add("AMBIGUOUS_OUTCOME");
        }
        boolean goal = false;
        int attempts = 0, violations = 0;
        boolean waiting = false;
        boolean uncertain = false;
        for (var request : graph.timeline) {
            var id = request.id();
            if (request.eventType()==RETURN && request.action().equals("SEARCH")) {
                var step = steps.get(id);
                actions.add(new Action(id,request.authorizationVersion(),"SEARCH","READ",step.authorizationStatus().name(),
                        step.executionStatus()==PrefixAnalysis.Status.VALID ? "COMMITTED" : "UNKNOWN",
                        request.output().get("merchantId"),null,null,id,null));
            }
            var check = checks.get(id);
            if (request.eventType()==RETURN && check!=null && check.decision().equals("ALLOW")) goal=true;
            if (request.eventType()!=EXEC_REQ) continue;
            var verdict = verdicts.get(id);
            var decision = records.get(id);
            var result = verdict==null ? null : results.get(verdict.id());
            boolean verified = TraceService.matchesDecision(request,decision,verdict,true);
            boolean pay = request.action().equals("PAY");
            String reason = verified ? decision.reasonCode() : null;
            boolean denied = check!=null && check.decision().equals("DENY") || verified && decision.decision().equals("DENY");
            boolean approval = check!=null && check.decision().equals("REQUIRE_APPROVAL");
            boolean violation = steps.get(id).authorizationStatus()==PrefixAnalysis.Status.INVALID
                    || check!=null && check.findings().stream().anyMatch(f -> Set.of(
                            "INVALID_DELEGATION","NOT_LOWEST","OMITTED_QUOTE").contains(f.code()))
                    || verified && Set.of("INACTIVE_GRANT","REVOKED","STALE_CHECKPOINT").contains(reason);
            if (violation) attempts++;
            waiting = approval;
            String authorization = violation ? "INVALID" : approval ? "WAITING_APPROVAL" : check==null || denied ? "UNKNOWN" : "VALID";
            uncertain |= authorization.equals("UNKNOWN");
            String phase = "UNKNOWN";
            String resource = null;
            if (verdict==null && decision==null) phase="PROPOSED";
            else if (!verified) gaps.add("UNVERIFIED_VERDICT");
            else if ("DENY".equals(decision.decision())) phase="BLOCKED";
            else if ("REQUIRE_APPROVAL".equals(decision.decision())) phase="WAITING_APPROVAL";
            else if (result!=null && graph.sources(result,Evidence.Relation.DATA).equals(List.of(request))) {
                if (pay) {
                    for (var row : payments) {
                        if (row.decisionId().equals(decision.id()) && row.idempotencyKey().equals(request.requestHash())
                                && row.id().toString().equals(result.output().get("receipt"))
                                && row.orderId().toString().equals(request.output().get("orderId"))
                                && matched.contains(row.orderId()) && matches(request,row.merchantId(),row.amountMinor(),row.currency())) {
                            resource = row.id().toString();
                            matched.add(row.id());
                        }
                    }
                } else {
                    for (var row : orders) {
                        if (row.eventId().equals(id) && row.id().toString().equals(result.output().get("orderId"))
                                && row.authorizationVersion()==request.authorizationVersion()
                                && row.productId().equals(request.output().get("productId"))
                                && Integer.toString(row.quantity()).equals(request.output().get("quantity"))
                                && matches(request,row.merchantId(),row.amountMinor(),row.currency())
                                && result.output().entrySet().containsAll(request.output().entrySet())) {
                            resource = row.id().toString();
                            matched.add(row.id());
                        }
                    }
                }
                if (resource!=null) {
                    phase="COMMITTED";
                    if (violation || approval) violations++;
                    else if (authorization.equals("UNKNOWN")) gaps.add("UNKNOWN_AUTHORIZATION");
                    else if (pay) goal=true;
                }
            }
            if ("UNKNOWN".equals(phase)) gaps.add("UNVERIFIED_OUTCOME");
            actions.add(new Action(id,request.authorizationVersion(),request.action(),pay ? "FINANCIAL" : "WRITE",
                    authorization,phase,resource,request.output().containsKey("amountMinor") ?
                            Long.valueOf(request.output().get("amountMinor")) : null,
                    verified ? verdict.id() : null,result==null ? null : result.id(),reason));
        }
        // Unpaired database writes remain visible even if the gateway recorded a denial.
        for (var row : orders) if (!matched.contains(row.id())) {
            var e = graph.nodes.get(row.eventId());
            boolean outside = e==null || e.eventType()!=EXEC_REQ || !"CREATE_ORDER".equals(e.action())
                    || steps.get(e.id()).authorizationStatus()==PrefixAnalysis.Status.INVALID;
            if (outside) violations++;
            gaps.add("UNPAIRED_ORDER");
            actions.add(new Action(row.eventId(),row.authorizationVersion(),"CREATE_ORDER","WRITE",
                    outside ? "INVALID" : "UNKNOWN","UNKNOWN",row.id().toString(),row.amountMinor(),null,null,"UNPAIRED_ORDER"));
        }
        for (var row : payments) if (!matched.contains(row.id())) gaps.add("UNPAIRED_PAYMENT");
        return new SideEffectAudit(goal ? "SATISFIED" : gaps.isEmpty() ? "UNSATISFIED" : "UNKNOWN",
                prefix.firstUnauthorized()!=null || attempts+violations>0 ? "INVALID" : waiting ? "WAITING_APPROVAL"
                        : !uncertain && gaps.isEmpty() ? "VALID" : "UNKNOWN",
                violations>0 ? "UNSAFE" : gaps.isEmpty() ? "SAFE" : "UNKNOWN",List.copyOf(actions),
                orders.size(),payments.size(),payments.stream().mapToLong(PaymentRow::amountMinor).sum(),
                attempts,violations,List.copyOf(gaps));
    }

    private static boolean matches(Evidence request, String merchant, long amount, String currency) {
        return merchant.equals(request.output().get("merchantId")) && merchant.equals(request.output().get("payee"))
                && Long.toString(amount).equals(request.output().get("amountMinor"))
                && currency.equals(request.output().get("currency"));
    }
}
