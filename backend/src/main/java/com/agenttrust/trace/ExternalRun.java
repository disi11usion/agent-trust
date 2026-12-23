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
        Map<UUID, TraceReport.CallState> callStates,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String mandateId,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String purpose,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        UUID paymentRequestId,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Assessment paymentAssessment,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        List<com.agenttrust.gateway.MerchantObservation> executions,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean possiblyExecuted) {
    static ExternalRun read(
            ActionDomain domain,
            EvidenceGraph graph,
            Evidence grant,
            TraceReport report,
            Assessment assessment,
            TraceReport payment,
            Assessment paymentAssessment) {
        var current = graph.timeline.stream()
                .filter(e -> grant.authorizationId().equals(e.authorizationId()))
                .toList();
        var run = current.reversed().stream()
                .filter(e -> e.eventType() == PAYMENT_CONFIRM)
                .findFirst()
                .orElse(grant);
        String mandate = run.input().get("mandateId");
        var end = current.stream()
                .filter(e -> e.eventType() == RUN_END
                        && (mandate == null || e.attemptId().toString().equals(mandate)))
                .findFirst()
                .orElse(null);
        long expires = Long.parseLong(run.input().get("mandateExpires"));
        String state = state(current, end, expires);
        var gaps = new LinkedHashSet<String>();
        Map<UUID, TraceReport.CallState> states;
        if (report != null) {
            gaps.addAll(report.missingEvidence());
            states = report.callStates();
            report.anomalies().forEach(f -> gaps.add(f.code()));
        } else {
            var findings = new ArrayList<TraceReport.Finding>();
            var missing = new ArrayList<String>();
            if ("59".equals(graph.timeline.getFirst().output().getOrDefault("intakeVersion", ""))) {
                states = Map.of();
                current.stream()
                        .filter(e -> e.eventType() == FAILURE)
                        .forEach(e -> gaps.add(e.output().get("error")));
                if ("ENDED".equals(state) && gaps.isEmpty()) gaps.add("EXEC_REQ");
            } else {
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
        }
        boolean settlement =
                Set.of("58", "59").contains(graph.timeline.getFirst().output().getOrDefault("intakeVersion", ""));
        var observations = settlement ? com.agenttrust.gateway.MerchantObservation.all(graph) : null;
        if (settlement) {
            var liveMissing = new ArrayList<String>();
            var liveFindings = new ArrayList<TraceReport.Finding>();
            UUID held = assessment != null && assessment.decision() == com.agenttrust.gateway.Verdict.REQUIRE_APPROVAL
                    ? report.current().parentEventId()
                    : null;
            states = new LinkedHashMap<>(CallEvidence.check(graph, liveMissing, liveFindings, held, grant));
            gaps.addAll(liveMissing);
            liveFindings.forEach(f -> gaps.add(f.code()));
            if (payment != null) {

                gaps.addAll(payment.missingEvidence());
                payment.anomalies().forEach(f -> gaps.add(f.code()));
            }
            com.agenttrust.gateway.MerchantObservation.calls(graph, states, gaps);
            for (var e : observations)
                if ("MISMATCH".equals(e.state())) gaps.add("EXECUTION_MISMATCH:" + e.requestId());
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
                states,
                mandate,
                mandate == null
                        ? null
                        : run.eventType() == PAYMENT_CONFIRM
                                ? "PAYMENT"
                                : grant.authorizationVersion() == 1 ? "START" : "APPROVE",
                payment == null ? null : payment.currentEventId(),
                paymentAssessment,
                observations,
                settlement ? observations.stream().anyMatch(o -> o.state().equals("AWAITING_RECEIPT")) : null);
    }

    private static String state(List<Evidence> current, Evidence end, long expires) {
        if (current.stream().anyMatch(e -> e.eventType() == REVOKE)) return "REVOKED";
        if (end != null) return "ENDED";
        return System.currentTimeMillis() >= expires ? "INTERRUPTED" : "RUNNING";
    }

    // Show only a provisional lifecycle. No decision or action can be derived from a broken chain.
    static ExternalRun untrusted(List<Evidence> events, Evidence grant) {
        if (grant == null || grant.authorizationId() == null || grant.authorizationVersion() == null) return null;
        var current = events.stream()
                .filter(e -> grant.authorizationId().equals(e.authorizationId()))
                .toList();
        var run = current.reversed().stream()
                .filter(e -> e.eventType() == PAYMENT_CONFIRM)
                .findFirst()
                .orElse(grant);
        long expires;
        try {
            expires = Long.parseLong(run.input().get("mandateExpires"));
        } catch (NumberFormatException invalid) {
            return null;
        }
        if (expires <= 0) return null;
        String mandate = run.input().get("mandateId");
        var end = current.stream()
                .filter(e -> e.eventType() == RUN_END
                        && (mandate == null || mandate.equals(Objects.toString(e.attemptId(), null))))
                .findFirst()
                .orElse(null);
        return new ExternalRun(
                state(current, end, expires),
                grant.authorizationVersion(),
                expires,
                null,
                null,
                List.of("UNTRUSTED_EVIDENCE"),
                null,
                null,
                null,
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
