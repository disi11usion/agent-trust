package com.agenttrust.trace;

import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.*;
import com.agenttrust.task.TaskRepository;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Invert the existing per-request analysis within one verified snapshot. No propagation by adjacency. */
@Service
public class ForwardTrace {
    private final TaskRepository tasks;
    private final EvidenceRepository store;
    private final DomainRegistry domains;
    private final EvidenceVerifier verifier;
    private final TraceReconstructor reconstructor;

    public ForwardTrace(
            TaskRepository tasks,
            EvidenceRepository store,
            DomainRegistry domains,
            EvidenceVerifier verifier,
            TraceReconstructor reconstructor) {
        this.tasks = tasks;
        this.store = store;
        this.domains = domains;
        this.verifier = verifier;
        this.reconstructor = reconstructor;
    }

    public record Hit(
            UUID requestId, long eventNo, String action, int authorizationVersion, List<RiskSignal> signals) {}

    public record Result(UUID taskId, UUID sourceEventId, String historyHash, List<Hit> requests) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result requests(UUID taskId, String owner, UUID sourceId) {
        var task = tasks.owned(taskId, owner);
        if (!store.containsEvent(taskId, sourceId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var domain = domains.of(task);
        try {
            var events = store.events(taskId, Long.MAX_VALUE);
            var full = new EvidenceGraph(taskId, sourceId, events, store.edges(taskId, Long.MAX_VALUE));
            var integrity = verifier.verify(full, domain.id());
            if (!integrity.trusted()
                    || !owner.equals(events.getFirst().output().get("user"))
                    || !task.originalRequest().equals(events.getFirst().output().get("request")))
                throw new JournalConflict("UNVERIFIED_HISTORY");
            var source = full.nodes.get(sourceId);
            if (!UntrustedInputAnalysis.external(source)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            var hits = new ArrayList<Hit>();
            for (var event : events) {
                if (event.eventType() != Evidence.Kind.EXEC_REQ
                        || event.eventNo() <= source.eventNo()
                        || !Objects.equals(event.authorizationId(), source.authorizationId())
                        || !Objects.equals(event.authorizationVersion(), source.authorizationVersion())) continue;
                // describe builds lineage from this prefix only, including siblings needed for exposure checks.
                var report = reconstructor.describe(domain, taskId, event.id(), full.prefix(event), integrity, _ -> {});
                var signals = report.riskSignals().stream()
                        .filter(s -> sourceId.equals(s.sourceEventId()))
                        .toList();
                if (!signals.isEmpty())
                    hits.add(new Hit(
                            event.id(), event.eventNo(), event.action(), event.authorizationVersion(), signals));
            }
            return new Result(taskId, sourceId, events.getLast().historyHash(), List.copyOf(hits));
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException malformed) {
            throw new JournalConflict("MALFORMED_EVIDENCE");
        }
    }
}
