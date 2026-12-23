package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.*;
import com.agenttrust.task.TaskRepository;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Read-only observations of agent calls. Never a grant, a gateway input or proof of execution. */
@Service
public class CallHistory {
    public enum Status {
        INCOMPLETE,
        COMPLETED,
        FAILED
    }

    public record Attempt(
            String callKey,
            UUID attemptId,
            UUID startEventId,
            String startKind,
            int authorizationVersion,
            String agentId,
            String action,
            Instant startedAt,
            Status status,
            UUID terminalEventId,
            Evidence.Kind terminalKind,
            String toolName,
            String requestDigest,
            String toolStatus) {}

    private final TaskRepository tasks;
    private final DomainRegistry domains;
    private final CallStartRepository starts;
    private final EvidenceRepository store;
    private final EvidenceVerifier verifier;
    private final PlatformKeys keys;

    public CallHistory(
            TaskRepository tasks,
            DomainRegistry domains,
            CallStartRepository starts,
            EvidenceRepository store,
            EvidenceVerifier verifier,
            PlatformKeys keys) {
        this.tasks = tasks;
        this.domains = domains;
        this.starts = starts;
        this.store = store;
        this.verifier = verifier;
        this.keys = keys;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Attempt> calls(UUID id, String user) {
        var task = tasks.owned(id, user);
        var records = starts.starts(id);

        var graph = verifiedHistory(task);
        return attempts(records, graph, graph.timeline.getFirst(), domains.of(task));
    }

    public record Rejection(
            RejectedAttempt attempt,
            String rejectionStage,
            String signatureStatus,
            String callerStatus,
            String authorizationStatus) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Rejection> rejections(UUID id, String user) {
        var task = tasks.owned(id, user);
        var rows = starts.rejections(id);
        if (rows.isEmpty()) return List.of();
        var graph = verifiedHistory(task);
        var root = graph.timeline.getFirst();
        var domain = domains.of(task);
        var grants = new HashMap<UUID, Evidence>();
        for (var event : graph.timeline) if (event.eventType() == AUTHORIZE) grants.put(event.authorizationId(), event);
        var results = new ArrayList<Rejection>();
        for (var row : rows) {
            if (!row.verified(root, domain.id(), keys)) throw new JournalConflict("INVALID_REJECTION_SIGNATURE");
            var caller = row.callerEventId() == null ? null : graph.nodes.get(row.callerEventId());
            var grant = grants.get(row.authorizationId());
            if (caller != null && !caller.eventHash().equals(row.callerEventHash())
                    || grant != null
                            && (!grant.eventHash().equals(row.authorizationDigest())
                                    || !grant.authorizationVersion().equals(row.authorizationVersion())))
                throw invalid();
            results.add(new Rejection(
                    row,
                    RejectedAttempt.STAGE,
                    "VERIFIED",
                    caller == null ? "UNKNOWN" : "VERIFIED",
                    grant == null ? "UNKNOWN" : "VERIFIED"));
        }
        return List.copyOf(results);
    }

    /** Recheck independent starts against the very same locked history used by the writer. */
    public List<Evidence> checkedEvents(com.agenttrust.task.Task task) {
        var graph = verifiedHistory(task);
        attempts(starts.starts(task.id()), graph, graph.timeline.getFirst(), domains.of(task));
        return graph.timeline;
    }

    private EvidenceGraph verifiedHistory(com.agenttrust.task.Task task) {
        var id = task.id();
        var events = store.events(id, Long.MAX_VALUE);
        if (events.isEmpty()) throw invalid();
        var root = events.getFirst();
        var graph = new EvidenceGraph(id, root.id(), events, store.edges(id, Long.MAX_VALUE));
        var domain = domains.of(task);
        var integrity = verifier.verify(graph, domain.id());
        if (integrity.signatureValid()
                && integrity.historyValid()
                && integrity.hashDagValid()
                && graph.errors.stream().anyMatch(error -> error.startsWith("REUSED_CALL:")))
            throw new JournalConflict("CONFLICTING_CALL_HISTORY");
        if (!integrity.trusted()
                || !task.userId().equals(root.output().get("user"))
                || !task.originalRequest().equals(root.output().get("request"))) throw invalid();

        return graph;
    }

    private List<Attempt> attempts(
            List<CallStart> records, EvidenceGraph graph, Evidence root, com.agenttrust.domain.ActionDomain domain) {
        var events = graph.timeline;
        var scope = domain.evidenceProfile().toolScope();
        boolean external = root.schemaVersion() == Evidence.EXTERNAL;
        if (!external) ToolCoverage.checkStarts(events, records, scope);
        else if (!records.isEmpty()) throw invalid();
        var terminals = new HashMap<UUID, Evidence>();
        for (var event : events) {
            var kind = event.eventType();
            if (kind == RETURN
                    || kind == FAILURE
                    || kind == EXEC_REQ
                    || kind == DECISION && domain.decisionEndsCall(event.action())) {
                if (terminals.put(event.attemptId(), event) != null) throw new JournalConflict("CONFLICTING_TERMINALS");
            }
        }
        var attempts = new ArrayList<Attempt>();
        if (external) {
            for (var start : events) {
                if (start.eventType() != ACCEPT && start.eventType() != RETRY) continue;
                var last = terminals.get(start.attemptId());
                var state = last == null
                        ? Status.INCOMPLETE
                        : last.eventType() == FAILURE ? Status.FAILED : Status.COMPLETED;
                var tool = scope.action().equals(start.action()) ? scope.name() : null;
                attempts.add(new Attempt(
                        start.delegationId().toString(),
                        start.attemptId(),
                        start.id(),
                        start.eventType().name(),
                        start.authorizationVersion(),
                        start.agentId(),
                        start.action(),
                        start.occurredAt(),
                        state,
                        last == null ? null : last.id(),
                        last == null ? null : last.eventType(),
                        tool,
                        start.input().get("requestDigest"),
                        tool == null
                                ? null
                                : last == null ? "UNKNOWN" : last.output().getOrDefault("error", "RETURNED")));
            }
            return List.copyOf(attempts);
        }
        for (var start : records) {
            if (!start.verified(root, domain.id(), keys)) throw invalid();
            var accepted = graph.nodes.get(start.startEventId());
            var terminal = terminals.get(start.attemptId());
            if (accepted != null && !start.matches(accepted) || accepted == null && terminal != null) throw invalid();
            Status status = terminal == null
                    ? Status.INCOMPLETE
                    : terminal.eventType() == FAILURE ? Status.FAILED : Status.COMPLETED;
            attempts.add(new Attempt(
                    start.callKey(),
                    start.attemptId(),
                    start.startEventId(),
                    start.startKind(),
                    start.authorizationVersion(),
                    start.agentId(),
                    start.action(),
                    start.startedAt().toInstant(),
                    status,
                    terminal == null ? null : terminal.id(),
                    terminal == null ? null : terminal.eventType(),
                    scope.action().equals(start.action()) ? scope.name() : null,
                    accepted == null ? null : accepted.input().get("requestDigest"),
                    scope.action().equals(start.action())
                            ? ToolCoverage.status(accepted, terminal, graph, scope)
                            : null));
        }
        return List.copyOf(attempts);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Unverified call history");
    }
}
