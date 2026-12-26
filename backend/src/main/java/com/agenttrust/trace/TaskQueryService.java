package com.agenttrust.trace;

import static com.agenttrust.evidence.TraceTiming.measure;
import static com.agenttrust.protocol.Registry.guard;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.evidence.HistoryAnchors;
import com.agenttrust.ledger.*;
import com.agenttrust.persistence.TaskRepository;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public class TaskQueryService {
    private final EvidenceJournal journal;
    private final ExecutorReconciliation audit;
    private final TransactionTemplate snapshot;

    TaskQueryService(EvidenceJournal journal, ExecutorReconciliation audit, PlatformTransactionManager manager) {
        this.journal = journal;
        this.audit = audit;
        snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public List<TaskRepository.Summary> recent(String owner) {
        return journal.tasks().recent(owner);
    }

    private TaskHistory read(UUID task, String owner) {
        return snapshot.execute(_ -> journal.load(task, owner, false));
    }

    public JsonNode view(UUID task, String owner) {
        return new TraceReportBuilder(read(task, owner)).report(null);
    }

    public JsonNode trace(UUID id, String owner, UUID fieldEvent, String field) {
        return com.agenttrust.evidence.TraceTiming.trace(() -> report(id, owner, fieldEvent, field));
    }

    private JsonNode report(UUID id, String owner, UUID fieldEvent, String field) {
        var task = measure("lookup", () -> journal.taskForEvent(id));
        var h = read(task, owner);
        if (field != null || fieldEvent != null) {
            var inspection = h.inspections().get(fieldEvent == null ? id : fieldEvent);
            guard(
                    inspection != null
                            && inspection.findings().stream()
                                    .anyMatch(f -> f.field().equals(field)),
                    404,
                    "FIELD");
        }
        return new TraceReportBuilder(h).report(id, fieldEvent, field);
    }

    public JsonNode checkpoint(UUID id, String owner) {
        var h = read(id, owner);
        return obj(kv("line", new HistoryAnchors.Pin(id, h.all().size(), h.head()).line()));
    }

    public JsonNode compare(UUID id, String owner) {
        // Release the database connection before contacting an executor.
        return audit.compare(read(id, owner));
    }
}
