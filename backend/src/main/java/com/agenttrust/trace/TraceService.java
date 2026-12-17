package com.agenttrust.trace;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class TraceService {
    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final DecisionRepository decisionStore;
    private final LedgerRepository ledger;
    private final EvidenceRepository store;
    private final TraceReconstructor reconstructor;
    private final EvidenceVerifier verifier;

    private final Telemetry telemetry;

    TraceService(
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            DecisionRepository decisionStore,
            LedgerRepository ledger,
            EvidenceRepository store,
            TraceReconstructor reconstructor,
            EvidenceVerifier verifier,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.decisionStore = decisionStore;
        this.ledger = ledger;
        this.store = store;
        this.reconstructor = reconstructor;
        this.verifier = verifier;
    }

    record PaymentPreview(
            String productId,
            String merchantId,
            String currency,
            String quantity,
            String amountMinor,
            String payee,
            Verdict upstreamDecision) {}

    record Review(
            TraceReport report,
            Assessment historicalAssessment,
            Decision recordedDecision,
            boolean authorizationActiveNow,
            PaymentPreview paymentPreview,
            String recordedDecisionStatus,
            ExecutionCheck execution) {}

    record History(
            List<Evidence> events,
            List<Evidence.Edge> dependencies,
            List<Decision> decisions,
            ProcurementService.Proposal proposal) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Review review(UUID id, String user) {
        var target = tasks.target(id, user);
        var task = tasks.owned(target.taskId(), user);
        return review(task, snapshot(task, id, target.eventNo()));
    }

    Review review(Task task, Snapshot snapshot) {
        var report = snapshot.report();
        var id = report.currentEventId();
        var decisions = decisionStore.decisions(task.id());
        var decision = decisions.stream()
                .filter(d -> d.eventId().equals(id))
                .findFirst()
                .orElse(null);
        var execution = snapshot.trusted()
                ? ExecutionCheck.verify(
                        snapshot.full(), id, decisions, ledger.orders(task.id()), ledger.payments(task.id()))
                : ExecutionCheck.unknown(snapshot.issue());
        var verdict = snapshot.trusted() ? snapshot.full().nodes.get(execution.verdictId()) : null;
        var status = snapshot.trusted() && verdict == null && decision == null
                ? "ABSENT"
                : matchesDecision(report.current(), decision, verdict)
                                && !execution.gaps().contains("AMBIGUOUS_OUTCOME")
                                && !execution.gaps().contains("AMBIGUOUS_DECISION")
                        ? "VERIFIED"
                        : "UNVERIFIED";
        var auth = report.authorization();
        boolean live = auth != null
                && report.integrity().trusted()
                && authorizations.active(task.id(), auth.authorizationVersion());
        var assessment = assess(task, report);
        PaymentPreview preview = null;
        if (report.integrity().trusted() && report.current() != null) {
            var values = report.current().output();
            preview = new PaymentPreview(
                    values.get("productId"),
                    values.get("merchantId"),
                    values.get("currency"),
                    values.get("quantity"),
                    values.get("amountMinor"),
                    values.get("payee"),
                    assessment.decision());
        }
        return new Review(report, assessment, decision, live, preview, status, execution);
    }

    static boolean matchesDecision(Evidence request, Decision decision, Evidence verdict) {
        if (request == null || verdict == null || decision == null) return false;
        var proof = verdict.output();
        return request.action().equals(decision.action())
                && request.action().equals(verdict.action())
                && request.id().equals(verdict.parentEventId())
                && request.id().equals(decision.eventId())
                && decision.id().toString().equals(proof.get("decisionId"))
                && decision.requestHash() != null
                && decision.requestHash().equals(request.requestHash())
                && decision.requestHash().equals(proof.get("requestHash"))
                && decision.decision().name().equals(proof.get("decision"))
                && decision.reasonCode().equals(proof.get("reason"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    History history(UUID task, String user) {
        return loadHistory(tasks.owned(task, user));
    }

    private History loadHistory(Task owned) {
        var task = owned.id();
        var proposal = owned.status() == TaskStatus.PENDING_CONFIRMATION ? ProcurementService.proposal(owned) : null;
        return new History(
                store.events(task, Long.MAX_VALUE),
                store.edges(task, Long.MAX_VALUE),
                decisionStore.decisions(task),
                proposal);
    }

    record Snapshot(TraceReport report, EvidenceGraph full, String issue) {
        boolean trusted() {
            return issue == null;
        }
    }

    // Fast path: two bulk reads, one verification pass and one traversal.
    // Retry only a bounded historical read if the later suffix cannot be trusted.
    Snapshot snapshot(Task task, UUID id, long boundary) {
        try {
            EvidenceGraph full;
            try {
                full = new EvidenceGraph(
                        task.id(), id, store.events(task.id(), Long.MAX_VALUE), store.edges(task.id(), Long.MAX_VALUE));
            } catch (ResponseStatusException malformed) {
                if (malformed.getStatusCode().value() != 422) throw malformed;
                return fallback(task, id, boundary, null, "MALFORMED_HISTORY");
            }
            var integrity = telemetry.observe("agenttrust.evidence.verify", () -> verifier.verify(full));
            if (!integrity.trusted()
                    && (full.errors.contains("GRAPH_LIMIT")
                            || !full.timeline.isEmpty()
                                    && full.timeline.getLast().eventNo() > boundary))
                return fallback(task, id, boundary, full, "UNVERIFIED_HISTORY");
            var graph = integrity.trusted() ? full.prefix(full.nodes.get(id)) : full;
            var report = reconstructor.describe(task.id(), id, graph, integrity, _ -> {});
            return new Snapshot(report, full, integrity.trusted() ? null : "UNVERIFIED_HISTORY");
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException malformed) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Malformed evidence");
        }
    }

    private Snapshot fallback(Task task, UUID id, long boundary, EvidenceGraph full, String issue) {
        var report = reconstructor.reconstruct(
                task.id(), id, store.events(task.id(), boundary), store.edges(task.id(), boundary));
        return new Snapshot(report, full, issue);
    }

    Assessment assess(Task task, TraceReport report) {
        if (!report.integrity().trusted() || report.authorization() == null)
            return Assessment.deny("UNTRUSTED_EVIDENCE");
        var auth = report.authorization();
        if (!task.originalRequest().equals(report.root().output().get("request"))
                || !task.userId().equals(report.root().output().get("user")))
            return Assessment.deny("SNAPSHOT_MISMATCH");
        Intent original = Intent.parse(task.originalRequest());
        Intent intent = original;
        Evidence candidate = null;
        if (auth.authorizationVersion() != 1) {
            if (auth.authorizationVersion() != 2 || original.type() != Intent.Type.UNRESOLVED) {
                return Assessment.deny("INVALID_REPLACEMENT");
            }
            var timeline = report.executionTimeline();
            int index = timeline.indexOf(auth);
            if (index < 3) return Assessment.deny("INVALID_REPLACEMENT");
            candidate = timeline.get(index - 3);
            var verdict = timeline.get(index - 2);
            var revoked = timeline.get(index - 1);
            if (candidate.eventType() != Evidence.Kind.EXEC_REQ
                    || !"CREATE_ORDER".equals(candidate.action())
                    || verdict.eventType() != Evidence.Kind.VERDICT
                    || !candidate.id().equals(verdict.parentEventId())
                    || !Verdict.REQUIRE_APPROVAL.name().equals(verdict.output().get("decision"))
                    || !candidate.requestHash().equals(verdict.output().get("requestHash"))
                    || revoked.eventType() != Evidence.Kind.REVOKE
                    || !verdict.id().equals(revoked.parentEventId())) {
                return Assessment.deny("INVALID_REPLACEMENT");
            }
            intent = original.approved(candidate);
        }
        var grant = authorizations.grant(task.id(), auth.authorizationVersion());
        if (!grant.id().equals(auth.authorizationId())
                || grant.intentVersion() != grant.version()
                || !authorizations.matchesIntent(task.id(), grant.intentVersion(), intent)
                || !Objects.equals(intent.maximumBudget(), grant.maximumBudget())
                || !String.join(",", intent.actions()).equals(grant.actions())
                || !grant.snapshot(intent, candidate).equals(auth.output())) {
            return Assessment.deny("SNAPSHOT_MISMATCH");
        }
        var assessment = Assessment.evaluate(report);
        if (candidate != null && assessment.decision() == Verdict.ALLOW) {
            var values = report.current().output();
            for (String field : ParameterLineage.FIELDS) {
                if (!Objects.equals(candidate.output().get(field), values.get(field))) {
                    String reason = "APPROVED_PARAMETERS_CHANGED";
                    var finding = new TraceReport.Finding(
                            reason,
                            report.currentEventId(),
                            field + "=" + candidate.output().get(field),
                            field + "=" + values.get(field));
                    return new Assessment(Verdict.DENY, reason, report.currentEventId(), List.of(finding));
                }
            }
        }
        return assessment;
    }
}
