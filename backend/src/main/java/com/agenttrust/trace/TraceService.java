package com.agenttrust.trace;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.authorization.Proposal;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.domain.RulesVersion;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.Assessment;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.ExecutionCheck;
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
            ExecutionCheck execution,
            RulesVersion rules,
            Decision.DetailStatus decisionDetailsStatus) {
        @com.fasterxml.jackson.annotation.JsonProperty("recordedFindings")
        public List<TraceReport.Finding> recordedFindings() {
            return decisionDetailsStatus == Decision.DetailStatus.VERIFIED && "VERIFIED".equals(recordedDecisionStatus)
                    ? recordedDecision.findings()
                    : List.of();
        }
    }

    public sealed interface GraphView permits History, DamagedGraph {}

    public record DamagedGraph(
            List<tools.jackson.databind.JsonNode> events,
            List<Evidence.Edge> dependencies,
            List<Decision> decisions,
            Proposal proposal,
            GraphIntegrity integrity)
            implements GraphView {}

    public record History(
            List<Evidence> events,
            List<Evidence.Edge> dependencies,
            List<Decision> decisions,
            Proposal proposal,

            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ExternalRun run,

            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            GraphIntegrity integrity)
            implements GraphView {}

    public record GraphIntegrity(boolean trusted, List<String> unverifiedSegments) {}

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
        return new Review(
                report,
                assessment,
                decision,
                live,
                preview,
                status,
                execution,
                RulesVersion.inspect(domain, report.root(), snapshot.trusted()),
                status.equals("ABSENT") ? Decision.DetailStatus.ABSENT : Decision.details(decision, verdict));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public History history(UUID task, String user) {
        return loadHistory(tasks.owned(task, user));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GraphView graph(UUID task, String user) {
        var owned = tasks.owned(task, user);
        try {
            return loadHistory(owned);
        } catch (ResponseStatusException malformed) {
            if (malformed.getStatusCode().value() != 422) throw malformed;
            var rows = store.storedGraphRows(task);
            if (rows.stream().noneMatch(e -> e.path("schemaVersion").asInt(0) == Evidence.EXTERNAL)) throw malformed;
            return new DamagedGraph(
                    rows,
                    store.edges(task, Long.MAX_VALUE),
                    decisionStore.decisions(task),
                    null,
                    new GraphIntegrity(false, List.of("MALFORMED_EVIDENCE")));
        }
    }

    private History loadHistory(Task owned) {
        var task = owned.id();
        var proposal = owned.status() == TaskStatus.PENDING_CONFIRMATION
                ? Proposal.of(owned, domains.of(owned).intent(owned.originalRequest()))
                : null;
        var events = store.events(task, Long.MAX_VALUE);
        var edges = store.edges(task, Long.MAX_VALUE);
        var decisions = decisionStore.decisions(task);
        if (events.stream().noneMatch(e -> e.schemaVersion() == Evidence.EXTERNAL))
            return new History(events, edges, decisions, proposal, null, null);
        var view = ExternalHistory.inspect(
                owned, events, edges, domains.of(owned), verifier, reconstructor, report -> assess(owned, report));
        return new History(events, edges, decisions, proposal, view.run(), view.integrity());
    }

    public record Snapshot(TraceReport report, EvidenceGraph full, String issue) {
        public boolean trusted() {
            return issue == null;
        }
    }

    // Fast path: two bulk reads, one verification pass and one traversal.
    // Retry only a bounded historical read if the later suffix cannot be trusted.
    public Snapshot snapshot(Task task, UUID id, long boundary) {
        return snapshot(task, id, boundary, false);
    }

    public Snapshot executionSnapshot(Task task, UUID id, long boundary) {
        return snapshot(task, id, boundary, true);
    }

    private Snapshot snapshot(Task task, UUID id, long boundary, boolean executing) {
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
            if (executing && integrity.trusted()) RulesVersion.requireCurrent(domain, full.timeline.getFirst());
            boolean external =
                    !full.timeline.isEmpty() && full.timeline.getFirst().schemaVersion() == Evidence.EXTERNAL;
            if (!external
                    && !integrity.trusted()
                    && (full.errors.contains("GRAPH_LIMIT")
                            || !full.timeline.isEmpty()
                                    && full.timeline.getLast().eventNo() > boundary))
                return fallback(domain, task, id, boundary, full, "UNVERIFIED_HISTORY");
            var graph = !external && integrity.trusted() ? full.prefix(full.nodes.get(id)) : full;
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
        return new HistoricalAssessment(domains, authorizations).assess(task, report);
    }
}
