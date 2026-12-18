package com.agenttrust.trace;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.authorization.Proposal;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.Assessment;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TraceService {
    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final DecisionRepository decisionStore;
    private final DomainRegistry domains;
    private final EvidenceRepository store;
    private final TraceReconstructor reconstructor;
    private final EvidenceVerifier verifier;

    private final Telemetry telemetry;

    public TraceService(
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            DecisionRepository decisionStore,
            DomainRegistry domains,
            EvidenceRepository store,
            TraceReconstructor reconstructor,
            EvidenceVerifier verifier,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.decisionStore = decisionStore;
        this.domains = domains;
        this.store = store;
        this.reconstructor = reconstructor;
        this.verifier = verifier;
    }

    public record Review(
            TraceReport report,
            Assessment historicalAssessment,
            Decision recordedDecision,
            boolean authorizationActiveNow,
            Map<String, String> requestPreview,
            String recordedDecisionStatus,
            ExecutionCheck execution) {}

    public record History(
            List<Evidence> events, List<Evidence.Edge> dependencies, List<Decision> decisions, Proposal proposal) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Review review(UUID id, String user) {
        var target = tasks.target(id, user, true);
        var task = tasks.owned(target.taskId(), user);
        return review(task, snapshot(task, id, target.eventNo()));
    }

    public Review review(Task task, Snapshot snapshot) {
        var domain = domains.of(task);
        var report = snapshot.report();
        var id = report.currentEventId();
        var decisions = decisionStore.decisions(task.id());
        var decision = decisions.stream()
                .filter(d -> d.eventId().equals(id))
                .findFirst()
                .orElse(null);
        var execution = snapshot.trusted()
                ? domains.reconcile(task, snapshot.full(), id, decisions)
                : ExecutionCheck.unknown(snapshot.issue());
        var verdict = snapshot.trusted() ? snapshot.full().nodes.get(execution.verdictId()) : null;
        var status = snapshot.trusted() && verdict == null && decision == null
                ? "ABSENT"
                : Decision.matches(report.current(), decision, verdict)
                                && !execution.gaps().contains("AMBIGUOUS_OUTCOME")
                                && !execution.gaps().contains("AMBIGUOUS_DECISION")
                        ? "VERIFIED"
                        : "UNVERIFIED";
        var auth = report.authorization();
        boolean live = auth != null
                && report.integrity().trusted()
                && authorizations.active(task.id(), auth.authorizationVersion());
        var assessment = report.current() != null && report.current().eventType() == Evidence.Kind.FAILURE
                ? null
                : assess(task, report);
        Map<String, String> preview = null;
        if (report.integrity().trusted() && report.current() != null && assessment != null) {
            // The domain's request fields as recorded, beside the historical ruling on them.
            var values = report.current().output();
            var fields = new LinkedHashMap<String, String>();
            for (String field : domain.requestFields()) fields.put(field, values.get(field));
            fields.put("upstreamDecision", assessment.decision().name());
            preview = Collections.unmodifiableMap(fields);
        }
        return new Review(report, assessment, decision, live, preview, status, execution);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public History history(UUID task, String user) {
        return loadHistory(tasks.owned(task, user));
    }

    private History loadHistory(Task owned) {
        var task = owned.id();
        var proposal = owned.status() == TaskStatus.PENDING_CONFIRMATION
                ? Proposal.of(owned, domains.of(owned).intent(owned.originalRequest()))
                : null;
        return new History(
                store.events(task, Long.MAX_VALUE),
                store.edges(task, Long.MAX_VALUE),
                decisionStore.decisions(task),
                proposal);
    }

    public record Snapshot(TraceReport report, EvidenceGraph full, String issue) {
        public boolean trusted() {
            return issue == null;
        }
    }

    // Fast path: two bulk reads, one verification pass and one traversal.
    // Retry only a bounded historical read if the later suffix cannot be trusted.
    public Snapshot snapshot(Task task, UUID id, long boundary) {
        var domain = domains.of(task);
        try {
            EvidenceGraph full;
            try {
                full = new EvidenceGraph(
                        task.id(), id, store.events(task.id(), Long.MAX_VALUE), store.edges(task.id(), Long.MAX_VALUE));
            } catch (ResponseStatusException malformed) {
                if (malformed.getStatusCode().value() != 422) throw malformed;
                return fallback(domain, task, id, boundary, null, "MALFORMED_HISTORY");
            }
            var integrity = telemetry.observe("agenttrust.evidence.verify", () -> verifier.verify(full, domain.id()));
            if (!integrity.trusted()
                    && (full.errors.contains("GRAPH_LIMIT")
                            || !full.timeline.isEmpty()
                                    && full.timeline.getLast().eventNo() > boundary))
                return fallback(domain, task, id, boundary, full, "UNVERIFIED_HISTORY");
            var graph = integrity.trusted() ? full.prefix(full.nodes.get(id)) : full;
            var report = reconstructor.describe(domain, task.id(), id, graph, integrity, _ -> {});
            return new Snapshot(report, full, integrity.trusted() ? null : "UNVERIFIED_HISTORY");
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException malformed) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Malformed evidence");
        }
    }

    private Snapshot fallback(
            ActionDomain domain, Task task, UUID id, long boundary, EvidenceGraph full, String issue) {
        var report = reconstructor.reconstruct(
                domain, task.id(), id, store.events(task.id(), boundary), store.edges(task.id(), boundary));
        return new Snapshot(report, full, issue);
    }

    public Assessment assess(Task task, TraceReport report) {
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
            candidate = timeline.get(index - 3);
            var verdict = timeline.get(index - 2);
            var revoked = timeline.get(index - 1);
            if (candidate.eventType() != Evidence.Kind.EXEC_REQ
                    || verdict.eventType() != Evidence.Kind.VERDICT
                    || !candidate.id().equals(verdict.parentEventId())
                    || !Verdict.REQUIRE_APPROVAL.name().equals(verdict.output().get("decision"))
                    || !candidate.requestHash().equals(verdict.output().get("requestHash"))
                    || revoked.eventType() != Evidence.Kind.REVOKE
                    || !verdict.id().equals(revoked.parentEventId())) {
                return Assessment.deny("INVALID_REPLACEMENT");
            }
            var approved = domain.approvedIntent(request, candidate);
            if (approved.isEmpty()) return Assessment.deny("INVALID_REPLACEMENT");
            intent = approved.get();
        }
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
