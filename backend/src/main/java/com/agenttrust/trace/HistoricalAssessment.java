package com.agenttrust.trace;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Assessment;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.task.Task;
import java.util.*;

/** Rebuild the original authorization without consulting current execution eligibility. */
record HistoricalAssessment(DomainRegistry domains, AuthorizationRepository authorizations) {
    Assessment assess(Task task, TraceReport report) {
        if (!report.integrity().trusted() || report.authorization() == null)
            return Assessment.deny("UNTRUSTED_EVIDENCE");
        var domain = domains.of(task);
        var auth = report.authorization();
        String request = task.originalRequest();
        if (!request.equals(report.root().output().get("request"))
                || !task.userId().equals(report.root().output().get("user")))
            return Assessment.deny("SNAPSHOT_MISMATCH");
        var intent = domain.intent(request);
        Evidence candidate = null;
        if (auth.authorizationVersion() != 1) {
            // A replacement grant must directly follow a held request, its signed verdict and the revocation.
            var timeline = report.executionTimeline();
            int index = timeline.indexOf(auth);
            if (auth.authorizationVersion() != 2 || index < 3) return Assessment.deny("INVALID_REPLACEMENT");
            if (auth.schemaVersion() == Evidence.EXTERNAL) {
                var revoked = timeline.get(index - 1);
                if (revoked.eventType() != Evidence.Kind.REVOKE
                        || !"REPLACED".equals(revoked.output().get("reason")))
                    return Assessment.deny("INVALID_REPLACEMENT");
                candidate = timeline.stream()
                        .filter(e -> e.eventType() == Evidence.Kind.EXEC_REQ
                                && e.authorizationVersion() == 1
                                && e.id().toString().equals(auth.input().get("target")))
                        .findFirst()
                        .orElse(null);
                if (candidate == null) return Assessment.deny("INVALID_REPLACEMENT");
            } else {
                candidate = timeline.get(index - 3);
                var verdict = timeline.get(index - 2);
                var revoked = timeline.get(index - 1);
                if (candidate.eventType() != Evidence.Kind.EXEC_REQ
                        || verdict.eventType() != Evidence.Kind.VERDICT
                        || !candidate.id().equals(verdict.parentEventId())
                        || !Verdict.REQUIRE_APPROVAL
                                .name()
                                .equals(verdict.output().get("decision"))
                        || !candidate.requestHash().equals(verdict.output().get("requestHash"))
                        || revoked.eventType() != Evidence.Kind.REVOKE
                        || !verdict.id().equals(revoked.parentEventId())) {
                    return Assessment.deny("INVALID_REPLACEMENT");
                }
            }
            var approved = domain.approvedIntent(request, candidate);
            if (approved.isEmpty()) return Assessment.deny("INVALID_REPLACEMENT");
            intent = approved.get();
        }
        // Compare the signed scope against both the stored grant and the independently parsed intent.
        var grant = authorizations.grant(task.id(), auth.authorizationVersion());
        if (!grant.id().equals(auth.authorizationId())
                || grant.intentVersion() != grant.version()
                || !authorizations.matchesIntent(task.id(), grant.intentVersion(), intent)
                || !intent.limits().equals(grant.limits())
                || !String.join(",", intent.actions()).equals(grant.actions())
                || !domain.authorizationScope(request, intent, grant, candidate).equals(auth.output())) {
            return Assessment.deny("SNAPSHOT_MISMATCH");
        }
        var assessment = Assessment.evaluate(report, domain);
        if (candidate != null && assessment.decision() == Verdict.ALLOW) {
            var values = report.current().output();
            var changes = new ArrayList<TraceReport.Finding>();
            for (String field : domain.requestFields()) {
                if (!Objects.equals(candidate.output().get(field), values.get(field))) {
                    String reason = "APPROVED_PARAMETERS_CHANGED";
                    var finding = new TraceReport.Finding(
                            reason,
                            report.currentEventId(),
                            field + "=" + candidate.output().get(field),
                            field + "=" + values.get(field),
                            report.current().agentId(),
                            List.of(field),
                            List.of(candidate.id(), report.currentEventId()));
                    changes.add(finding);
                }
            }
            if (!changes.isEmpty())
                return new Assessment(
                        Verdict.DENY, changes.getFirst().code(), report.currentEventId(), List.copyOf(changes));
        }
        return assessment;
    }
}
