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

    private record Witness(Evidence start, String digest, Evidence terminal, String receiptDigest) {}

    private final TaskRepository tasks;
    private final CallHistory history;
    private final ExchangeRepository store;
    private final MerchantClient merchant;
    private final IntakeStore intake;
    private final SettlementStore settlements;
    private final IntakeProtocol protocol;
    private final TransactionTemplate snapshot;

    public MerchantReconciliation(
            TaskRepository tasks,
            CallHistory history,
            ExchangeRepository store,
            MerchantClient merchant,
            PlatformTransactionManager manager,
            IntakeStore intake,
            IntakeProtocol protocol,
            SettlementStore settlements) {
        this.settlements = settlements;
        this.intake = intake;
        this.protocol = protocol;
        this.tasks = tasks;
        this.history = history;
        this.store = store;
        this.merchant = merchant;
        snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Report compare(UUID task, String user) {
        var local = snapshot.execute(_ -> {
            var owned = tasks.owned(task, user);
            return new Local(
                    load(owned),
                    settlements.results(task),
                    owned.domainId().equals(com.agenttrust.scheduling.SchedulingDomain.ID));
        });
        var manifest = merchant.calls(task, local.meeting());
        String actor = local.meeting() ? "Calendar" : "Merchant";
        var remote = manifest.quotes();
        var entries = new ArrayList<Entry>();
        local.quotes().forEach((attempt, witness) -> {
            var row = remote.remove(attempt);
            entries.add(
                    new Entry(attempt, witness.start.agentId(), classify(witness, row), row == null ? 0 : row.count()));
        });
        remote.forEach((attempt, row) ->
                entries.add(new Entry(attempt, row.receipt().agentId(), Status.PLATFORM_MISSING, row.count())));
        var claims = manifest.executions();
        for (var row : local.results()) {
            var claim = claims.remove(row.requestId());
            var execution = new SettlementProofs(protocol, settlements)
                    .merchant("execution-receipt", row.receipt(), SettlementWire.Execution.class);
            var status = claim == null
                    ? Status.MERCHANT_MISSING
                    : claim.digest().equals(Canonical.sha256(row.receipt())) ? Status.MATCH : Status.CONTENT_MISMATCH;
            entries.add(new Entry(execution.attemptId(), actor, status, claim == null ? 0 : 1));
        }
        claims.values().forEach(c -> entries.add(new Entry(c.attemptId(), actor, Status.PLATFORM_MISSING, 1)));
        return new Report(task, List.copyOf(entries));
    }

    private record Local(Map<UUID, Witness> quotes, List<SettlementStore.ResultRow> results, boolean meeting) {}

    private Map<UUID, Witness> load(com.agenttrust.task.Task owned) {
        var task = owned.id();
        var events = history.checkedEvents(owned);
        if (events.getFirst().schemaVersion() == Evidence.EXTERNAL) return registered(task, events);
        require(AgentProofs.merchantRules(events.getFirst()));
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
                    new Witness(start, Canonical.sha256(ticket.bytes()), observations.get(start.id()), null));
        }
        return local;
    }

    private Map<UUID, Witness> registered(UUID task, List<Evidence> events) {
        var tickets = new HashMap<UUID, String>();
        var receipts = new HashMap<UUID, String>();
        for (var row : intake.rows(task)) {
            if (row.kind().equals("call-intent")) tickets.put(row.attemptId(), Canonical.sha256(row.response()));
            if (row.kind().equals("agent-result")) {
                var result = (IntakeProtocol.Result)
                        protocol.read(row.kind(), row.rawBody()).message();
                if (result.merchantReceipt() != null)
                    receipts.put(
                            row.attemptId(),
                            Canonical.sha256(result.merchantReceipt().bytes()));
            }
        }
        var entries = new LinkedHashMap<UUID, Witness>();
        for (var start : events) {
            if (!"SEARCH".equals(start.action()) || start.eventType() != ACCEPT && start.eventType() != RETRY) continue;
            var id = start.attemptId();
            entries.put(id, new Witness(start, tickets.get(id), null, receipts.get(id)));
        }
        return entries;
    }

    private Status classify(Witness local, MerchantClient.Call row) {
        if (row == null) return Status.MERCHANT_MISSING;
        var receipt = row.receipt();
        if (!local.digest.equals(receipt.ticketDigest())
                || !local.start.agentId().equals(receipt.agentId())
                || !receipt.requestDigest().equals(local.start.input().get("requestDigest")))
            return Status.CONTENT_MISMATCH;
        if (local.start.schemaVersion() == Evidence.EXTERNAL) {
            if (local.receiptDigest == null) return Status.PLATFORM_MISSING;
            return local.receiptDigest.equals(row.receiptDigest()) ? Status.MATCH : Status.CONTENT_MISMATCH;
        }
        var e = local.terminal;
        if (e == null || "RESULT_UNKNOWN".equals(e.output().get("error"))) return Status.PLATFORM_MISSING;
        return Long.toString(receipt.issuedAt()).equals(e.input().get("merchantIssuedAt"))
                        && row.receiptDigest().equals(e.input().get("merchantReceiptDigest"))
                        && receipt.responseDigest().equals(e.input().get("responseDigest"))
                ? Status.MATCH
                : Status.CONTENT_MISMATCH;
    }
}
