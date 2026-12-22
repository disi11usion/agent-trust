package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.CallHistory;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Compare independently acquired snapshots by attempt. This never repairs either side. */
@Service
public class MerchantReconciliation {
    public enum Status {
        MATCH,
        PLATFORM_MISSING,
        MERCHANT_MISSING,
        CONTENT_MISMATCH
    }

    public record Entry(UUID attemptId, String agentId, Status status, long merchantCount) {}

    public record Report(UUID taskId, List<Entry> entries) {}

    private record Witness(Evidence start, String digest, Evidence terminal) {}

    private final TaskRepository tasks;
    private final CallHistory history;
    private final ExchangeRepository store;
    private final MerchantClient merchant;
    private final TransactionTemplate snapshot;

    public MerchantReconciliation(
            TaskRepository tasks,
            CallHistory history,
            ExchangeRepository store,
            MerchantClient merchant,
            PlatformTransactionManager manager) {
        this.tasks = tasks;
        this.history = history;
        this.store = store;
        this.merchant = merchant;
        snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Report compare(UUID task, String user) {
        var local = snapshot.execute(_ -> load(task, user));
        var remote = merchant.calls(task);
        var entries = new ArrayList<Entry>();
        local.forEach((attempt, witness) -> {
            var row = remote.remove(attempt);
            entries.add(
                    new Entry(attempt, witness.start.agentId(), classify(witness, row), row == null ? 0 : row.count()));
        });
        remote.forEach((attempt, row) ->
                entries.add(new Entry(attempt, row.receipt().agentId(), Status.PLATFORM_MISSING, row.count())));
        return new Report(task, List.copyOf(entries));
    }

    private Map<UUID, Witness> load(UUID task, String user) {
        var owned = tasks.owned(task, user);
        var events = history.checkedEvents(owned);
        require("procurement-rules-4".equals(events.getFirst().output().get("rulesVersion")));
        var exchanges = store.load(task);
        var observations = new HashMap<UUID, Evidence>();
        for (var event : events)
            if (event.eventType() == INGEST || event.eventType() == FAILURE)
                observations.put(event.parentEventId(), event);
        var local = new LinkedHashMap<UUID, Witness>();
        for (var start : events) {
            if (!Ticket.remote(start) || start.eventType() != ACCEPT && start.eventType() != RETRY) continue;
            var ticket =
                    Envelope.JSON.readValue(exchanges.get(start.attemptId()).ticket(), Envelope.class);
            local.put(
                    start.attemptId(),
                    new Witness(start, Canonical.sha256(ticket.bytes()), observations.get(start.id())));
        }
        return local;
    }

    private Status classify(Witness local, MerchantClient.Call row) {
        if (row == null) return Status.MERCHANT_MISSING;
        var receipt = row.receipt();
        if (!local.digest.equals(receipt.ticketDigest())
                || !local.start.agentId().equals(receipt.agentId())
                || !receipt.requestDigest().equals(local.start.input().get("requestDigest")))
            return Status.CONTENT_MISMATCH;
        var e = local.terminal;
        if (e == null || "RESULT_UNKNOWN".equals(e.output().get("error"))) return Status.PLATFORM_MISSING;
        return Long.toString(receipt.issuedAt()).equals(e.input().get("merchantIssuedAt"))
                        && row.receiptDigest().equals(e.input().get("merchantReceiptDigest"))
                        && receipt.responseDigest().equals(e.input().get("responseDigest"))
                ? Status.MATCH
                : Status.CONTENT_MISMATCH;
    }
}
