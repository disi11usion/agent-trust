package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;

import java.util.*;

public final class EvidenceGraph {
    public final UUID taskId;
    public final List<Evidence> timeline;
    public final List<Edge> edges;
    public final Map<UUID, Evidence> nodes = new LinkedHashMap<>();
    public final Map<UUID, List<Edge>> incoming = new HashMap<>();
    public final Set<UUID> ancestors = new LinkedHashSet<>();
    public final Set<UUID> executionConflicts = new HashSet<>();
    public final Set<String> errors = new LinkedHashSet<>();

    public EvidenceGraph(UUID task, UUID current, List<Evidence> events, List<Edge> links) {
        taskId = task;
        timeline = List.copyOf(events);
        edges = List.copyOf(links);
        if (events.size() > 1024 || links.size() > 4096) {
            errors.add("GRAPH_LIMIT");
            return;
        }
        for (Evidence event : events) {
            if (!task.equals(event.taskId()) || nodes.put(event.id(), event) != null) errors.add("INVALID_NODE");
        }
        Set<Edge> seen = new HashSet<>();
        for (Edge edge : links) {
            if (!seen.add(edge)) errors.add("DUPLICATE_EDGE");
            if (!nodes.containsKey(edge.eventId()) || !nodes.containsKey(edge.upstreamId())) {
                errors.add("MISSING_ENDPOINT:" + edge.upstreamId());
                continue;
            }
            incoming.computeIfAbsent(edge.eventId(), _ -> new ArrayList<>()).add(edge);
        }
        if (!nodes.containsKey(current)) {
            errors.add("MISSING_CURRENT");
            return;
        }
        GraphValidation.validate(this);
    }

    // A verified graph is topologically ordered. The prefix shares only immutable records.
    private EvidenceGraph(EvidenceGraph full, int count) {
        taskId = full.taskId;
        timeline = List.copyOf(full.timeline.subList(0, count));
        for (var e : timeline) {
            nodes.put(e.id(), e);
            incoming.put(e.id(), List.copyOf(full.dependencies(e.id())));
        }
        edges = full.edges.stream()
                .filter(edge -> nodes.containsKey(edge.eventId()))
                .toList();
    }

    public EvidenceGraph prefix(Evidence target) {
        int count = Math.toIntExact(target.eventNo());
        return count == timeline.size() ? this : new EvidenceGraph(this, count);
    }

    // Only ancestors can explain the target. Preserve siblings separately as possible omissions.
    public void trace(UUID current) {
        ancestors.clear();
        if (!nodes.containsKey(current)) return;
        var queue = new ArrayDeque<UUID>();
        queue.add(current);
        while (!queue.isEmpty()) {
            UUID next = queue.remove();
            if (ancestors.add(next)) dependencies(next).forEach(edge -> queue.add(edge.upstreamId()));
        }
    }

    public List<Edge> dependencies(UUID id) {
        return incoming.getOrDefault(id, List.of());
    }

    public List<Evidence> sources(Evidence node, Relation relation) {
        return dependencies(node.id()).stream()
                .filter(edge -> edge.kind() == relation)
                .map(edge -> nodes.get(edge.upstreamId()))
                .toList();
    }
}
