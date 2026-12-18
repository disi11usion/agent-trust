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
            Evidence.Kind terminalKind) {}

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
        if (records.isEmpty()) return List.of();
        var events = store.events(id, Long.MAX_VALUE);
        if (events.isEmpty()) throw invalid();
        var root = events.getFirst();
        var graph = new EvidenceGraph(id, root.id(), events, store.edges(id, Long.MAX_VALUE));
        var domain = domains.of(task);
        if (!verifier.verify(graph, domain.id()).trusted()
                || !task.userId().equals(root.output().get("user"))
                || !task.originalRequest().equals(root.output().get("request"))) throw invalid();

        var terminals = new HashMap<UUID, Evidence>();
        for (var event : events) {
            var kind = event.eventType();
            if (kind == RETURN
                    || kind == FAILURE
                    || kind == EXEC_REQ
                    || kind == DECISION && domain.decisionEndsCall(event.action())) {
                if (terminals.put(event.attemptId(), event) != null) throw invalid();
            }
        }
        var attempts = new ArrayList<Attempt>();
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
                    terminal == null ? null : terminal.eventType()));
        }
        return List.copyOf(attempts);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Unverified call history");
    }
}
