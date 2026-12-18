package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.trace.TraceReport.Finding;

import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.trace.TraceReport;
import java.util.*;

public record Assessment(Verdict decision, String reasonCode, UUID firstDeviation, List<Finding> findings) {
    public static Assessment deny(String code) {
        return new Assessment(Verdict.DENY, code, null, List.of(new Finding(code, null, null, null)));
    }

    public static Assessment evaluate(TraceReport report, ActionDomain domain) {
        if (!report.integrity().trusted()) return deny("UNTRUSTED_EVIDENCE");
        if (report.authorization() == null || report.current() == null) return deny("INCOMPLETE");
        var findings = new ArrayList<>(report.anomalies());
        for (String missing : report.missingEvidence()) {
            findings.add(new Finding("MISSING_" + missing, null, null, null));
        }
        var scope = report.authorization().output();
        var approval = domain.approvalReason(scope, report.current());
        var actions = Set.of(scope.get("actions").split(","));
        Map<UUID, Long> positions = new HashMap<>();
        for (var e : report.executionTimeline()) {
            if (!report.causalNodes().contains(e.id())) continue;
            positions.put(e.id(), e.eventNo());
            if (e.eventType() == Kind.DELEGATE && !validDelegation(e, actions, domain)) {
                findings.add(new Finding("INVALID_DELEGATION", e.id(), domain.roleAction(e.agentId()), e.action()));
            }
            if (e.eventType() != Kind.EXEC_REQ) continue;
            boolean pendingApproval = approval.isPresent() && e.id().equals(report.currentEventId());
            if (!pendingApproval
                    && (!actions.contains(e.action())
                            || !domain.sideEffectActions().contains(e.action()))) {
                findings.add(new Finding("NOT_AUTHORIZED", e.id(), scope.get("actions"), e.action()));
            }
            findings.addAll(domain.checkRequest(e, scope));
        }
        if (!report.businessCompleteness() && findings.isEmpty()) return deny("INCOMPLETE");
        if (findings.isEmpty() && approval.isPresent()) {
            return new Assessment(Verdict.REQUIRE_APPROVAL, approval.get(), null, List.of());
        }
        if (findings.isEmpty()) return new Assessment(Verdict.ALLOW, "VERIFIED", null, List.of());
        var parents = new HashMap<UUID, List<Edge>>();
        for (var edge : report.causalGraph())
            parents.computeIfAbsent(edge.eventId(), _ -> new ArrayList<>()).add(edge);
        findings.replaceAll(f -> positions.containsKey(f.eventId())
                ? f.locate(
                        report.executionTimeline().get(Math.toIntExact(positions.get(f.eventId()) - 1)),
                        parents.getOrDefault(f.eventId(), List.of()),
                        report.parameterPaths())
                : f);
        findings.sort(Comparator.comparingLong(f -> positions.getOrDefault(f.eventId(), Long.MAX_VALUE)));
        var first = findings.getFirst();
        return new Assessment(
                Verdict.DENY,
                first.code(),
                positions.containsKey(first.eventId()) ? first.eventId() : null,
                List.copyOf(findings));
    }

    // A role may only be delegated its own action, with the permission the grant actually gives it.
    private static boolean validDelegation(Evidence e, Set<String> actions, ActionDomain domain) {
        var profile = domain.evidenceProfile();
        String allowed = domain.roleAction(e.agentId());
        String effective = actions.contains(allowed) ? allowed : "";
        boolean unscoped = profile.unscopedActions().contains(allowed);
        boolean proposalOnly = profile.proposalOnlyActions().contains(allowed) && !actions.contains(allowed);
        return !allowed.isEmpty()
                && (unscoped || proposalOnly || !effective.isEmpty())
                && allowed.equals(e.action())
                && "".equals(e.output().get("delegable"))
                && effective.equals(e.output().get("effective"));
    }
}
