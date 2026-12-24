package com.agenttrust.ledger;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

public final class HistoryFixture {
    private HistoryFixture() {}

    public static TaskHistory create() {
        return new TaskHistory(null, UUID.randomUUID(), "owner");
    }

    public static void add(TaskHistory history, Stored event) {
        history.add(event);
    }

    public static void inspect(TaskHistory history, UUID event, Inspection inspection) {
        history.inspections.put(event, inspection);
    }

    public static void catalog(TaskHistory history, int version, Map<String, String> catalog) {
        history.catalogs.put(version, catalog);
    }
}
