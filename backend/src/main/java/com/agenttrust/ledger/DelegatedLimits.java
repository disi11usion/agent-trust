package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

/** Both proposal and execution registrations can consume a shared ancestor's capacity. */
record DelegatedLimits(TaskHistory h, Stored request, Stored executor) {
    private void collect(Set<Delegation> path, Stored call) {
        if (call == null || h.delegations.isEmpty()) return;
        var start = h.byId.get(call.event().parentEventId());
        for (var d = h.delegations.get(start.event().parentEventId()); d != null; d = d.parent()) path.add(d);
    }

    Set<Delegation> path() {
        var path = new LinkedHashSet<Delegation>();
        collect(path, h.call(request));
        collect(path, executor);
        return path;
    }

    Set<UUID> full(Set<UUID> others) {
        var blocked = new LinkedHashSet<UUID>();
        var current = path();
        if (current.isEmpty() || others.isEmpty()) return blocked;
        var used = new HashMap<Delegation, Set<UUID>>();
        for (var v : h.current()) {
            if (!v.type().equals("VERDICT") || !str(v.reply(), "value").equals("TRUSTED")) continue;
            var other = id(v.body(), "requestId");
            if (!others.contains(other)
                    || !request.action().equals(h.byId.get(other).action())) continue;
            for (var d : new DelegatedLimits(h, h.byId.get(other), h.call(v)).path()) {
                if (!current.contains(d)) continue;
                var taken = used.computeIfAbsent(d, _ -> new LinkedHashSet<>());
                taken.add(other);
                if (taken.size() >= d.scope().cap(request.action())) {
                    blocked.add(d.event().id());
                    blocked.addAll(taken);
                }
            }
        }
        return blocked;
    }
}
