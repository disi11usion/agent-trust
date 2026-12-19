package com.agenttrust.trace;

import com.agenttrust.evidence.*;
import com.agenttrust.task.*;
import java.util.*;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Verify the complete committed history before exporting an existing checkpoint. Never sign or advance a pin. */
@Service
public class HistoryWitness implements SmartInitializingSingleton {
    private final HistoryAnchors anchors;
    private final TaskRepository tasks;
    private final EvidenceRepository evidence;
    private final EvidenceVerifier verifier;

    public HistoryWitness(
            HistoryAnchors anchors, TaskRepository tasks, EvidenceRepository evidence, EvidenceVerifier verifier) {
        this.anchors = anchors;
        this.tasks = tasks;
        this.evidence = evidence;
        this.verifier = verifier;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void afterSingletonsInstantiated() {
        inspect(false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<UUID, HistoryAnchors.Pin> inspect(boolean enroll) {
        // Always start from the external inventory, even when discovering newly committed tasks.
        var ids = new LinkedHashSet<>(anchors.tasks());
        if (enroll) ids.addAll(tasks.inventory());
        var verified = new HashMap<UUID, HistoryAnchors.Pin>();
        for (var id : ids) {
            var task = tasks.anchoredTask(id).orElseThrow(() -> new IllegalStateException("ANCHOR_TASK_MISSING"));
            verified.put(id, check(task));
        }
        return Map.copyOf(verified);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HistoryAnchors.Pin checkpoint(UUID id, String owner) {
        return check(tasks.owned(id, owner));
    }

    private HistoryAnchors.Pin check(Task task) {
        var events = evidence.events(task.id(), Long.MAX_VALUE);
        if (events.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "ANCHOR_TRUNCATED");
        var head = events.getLast();
        var graph = new EvidenceGraph(task.id(), head.id(), events, evidence.edges(task.id(), Long.MAX_VALUE));
        var result = verifier.verifyFull(graph, task.domainId());
        var root = events.getFirst().output();
        if (!result.trusted()
                || !task.userId().equals(root.get("user"))
                || !task.originalRequest().equals(root.get("request")))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    result.unverifiedSegments().stream()
                            .filter(issue -> issue.startsWith("ANCHOR_"))
                            .findFirst()
                            .orElse("UNVERIFIED_HISTORY"));
        return new HistoryAnchors.Pin(task.id(), head.eventNo(), head.historyHash());
    }
}
