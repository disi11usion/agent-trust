package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Assessment;
import java.util.*;

/** A read-only projection. RUN_END is a peer statement, never proof of a successful purchase. */
public record ExternalRun(
        String state,
        int version,
        long expiresAt,
        String outcome,
        String reason,
        List<String> gaps,
        UUID requestId,
        String requestHash,
        Assessment assessment,
        Map<UUID, TraceReport.CallState> callStates) {
    static ExternalRun read(
            ActionDomain domain, EvidenceGraph graph, Evidence grant, TraceReport report, Assessment assessment) {
        var current = graph.timeline.stream()
                .filter(e -> grant.authorizationId().equals(e.authorizationId()))
                .toList();
        var end = current.stream()
                .filter(e -> e.eventType() == RUN_END)
                .findFirst()
                .orElse(null);
        long expires = Long.parseLong(grant.input().get("mandateExpires"));
        String state = current.stream().anyMatch(e -> e.eventType() == REVOKE)
                ? "REVOKED"
                : end != null ? "ENDED" : System.currentTimeMillis() >= expires ? "INTERRUPTED" : "RUNNING";
        var gaps = new LinkedHashSet<String>();
        Map<UUID, TraceReport.CallState> states;
        if (report != null) {
            gaps.addAll(report.missingEvidence());
            states = report.callStates();
            report.anomalies().forEach(f -> gaps.add(f.code()));
        } else {
            var findings = new ArrayList<TraceReport.Finding>();
            var missing = new ArrayList<String>();
            // A query can finish at the comparison. Only its consumed inputs can cover a silent attempt.
            var comparison = current.reversed().stream()
                    .filter(e -> e.eventType() == RETURN && "COMPARE".equals(e.action()))
                    .findFirst();
            comparison.ifPresent(target -> {
                graph.trace(target.id());
                domain.checkEvidence(graph, grant, missing, findings);
            });
            states = CallEvidence.check(graph, missing, findings, null, grant);
            gaps.addAll(missing);
            findings.forEach(f -> gaps.add(f.code()));
            if (!state.equals("RUNNING")) {
                if (!"SEARCH_PRODUCT".equals(grant.output().get("intentType"))
                        || "ATTEMPT_ORDER".equals(grant.input().get("scenario"))) gaps.add("EXEC_REQ");
                if (comparison.isEmpty()) gaps.add("COMPARISON");
            }
        }
        if (state.equals("INTERRUPTED")) gaps.add("RUN_END");
        return new ExternalRun(
                state,
                grant.authorizationVersion(),
                expires,
                end == null ? null : end.output().get("status"),
                end == null ? null : end.output().get("reason"),
                List.copyOf(gaps),
                report == null ? null : report.currentEventId(),
                report == null ? null : report.requestHash(),
                assessment,
                states);
    }
}
