package com.agenttrust.ledger;

import com.agenttrust.contract.Scope;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;

public final class HistoryFixture {
    private HistoryFixture() {}

    public static TaskHistory create() {
        return new TaskHistory(null, UUID.randomUUID(), "owner");
    }

    public static TaskHistory scoped(Registry registry, Scope scope) {
        var journal = new EvidenceJournal(null, null, null, registry, null, null, null);
        var h = new TaskHistory(journal, UUID.randomUUID(), "owner");
        h.scope = scope;
        return h;
    }

    public static void add(TaskHistory history, Stored event) {
        history.add(event);
    }

    public static void inspect(TaskHistory history, UUID event, Inspection inspection) {
        history.inspections.put(event, inspection);
    }

    public static void catalog(TaskHistory history, int version, Map<String, String> catalog) {
        history.catalogs.put(version, catalog);
        if (history.store != null)
            history.frozen.putAll(history.store.registry().approved());
    }
}
