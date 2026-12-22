package com.agenttrust.workflow;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.Intent;
import com.agenttrust.evidence.*;
import com.agenttrust.evidence.ConfirmationRepository.Run;
import com.agenttrust.gateway.CriticalGateway.Outcome;
import com.agenttrust.gateway.RecordedOutcome;
import com.agenttrust.task.*;
import com.agenttrust.trace.CallHistory;
import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Service;

/** Only deterministic read-only calls may opt in. An independent start is never authority to run a tool. */
@Service
public class ConfirmationRecovery {
    private final TaskWorkflow workflow;
    private final ConfirmationRepository runs;
    private final EvidenceRepository store;
    private final CallJournal journal;
    private final PlatformKeys keys;
    private final RecordedOutcome recorded;
    private final CallHistory calls;

    public ConfirmationRecovery(
            TaskWorkflow workflow,
            ConfirmationRepository runs,
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            RecordedOutcome recorded,
            CallHistory calls) {
        this.workflow = workflow;
        this.runs = runs;
        this.store = store;
        this.journal = journal;
        this.keys = keys;
        this.recorded = recorded;
        this.calls = calls;
    }

    /** Explicit recovery cannot initiate a new confirmation or take over a live transaction. */
    public Outcome recover(UUID id, String user, int version, String inputs, DomainService service) {
        keys.requireSigner();
        return service.recover(id, user, version, inputs);
    }

    public record Entry(Run claim, TaskWorkflow.Confirmed confirmed, Outcome replay) {}

    // Caller holds the task lock. A resumed run must not issue another grant.
    public Entry begin(
            Task task, int version, String domain, String inputs, boolean explicit, Consumer<Intent> validate) {
        var id = task.id();
        var user = task.userId();
        require(version == 1 && task.domainId().equals(domain));
        var initial = store.events(id, 1);
        require(initial.size() == 1);
        var root = initial.getFirst();
        var digest = Canonical.hash(
                "mock-confirmation-v1", id, user, domain, root.id(), root.historyHash(), version, inputs);
        var previous = runs.find(id);
        require(!explicit || previous.isPresent());
        if (previous.isPresent()) {
            var saved = previous.get();
            require(root.id().equals(saved.rootEventId())
                    && digest.equals(saved.fingerprint())
                    && keys.verify(saved.keyId(), digest, saved.signature()));
            if (saved.eventId() != null) return new Entry(saved, null, recorded.confirmation(task, saved, keys));
            if (task.status() == TaskStatus.AUTHORIZED || task.status() == TaskStatus.CANCELLED)
                return new Entry(saved, null, null);
        }
        // Preserve unresolved attempts. Never infer a tool result from their logical keys.
        require(task.status() == TaskStatus.PENDING_CONFIRMATION);
        var attempts = calls.calls(id, user);
        require((previous.isPresent() || attempts.isEmpty())
                && attempts.stream().allMatch(a -> a.status() == CallHistory.Status.INCOMPLETE));
        var claim = previous.orElseGet(() -> Run.start(root, digest, keys));
        var confirmed = workflow.confirm(id, user, version, domain, intent -> {
            validate.accept(intent);
            if (previous.isEmpty()) journal.claim(claim);
        });
        return new Entry(claim, confirmed, null);
    }

    public Outcome complete(Run claim, Outcome outcome) {
        var id = claim.taskId();
        var event = store.events(id, Long.MAX_VALUE).stream()
                .filter(e -> e.id().equals(outcome.eventId()))
                .findFirst()
                .orElseThrow();
        runs.complete(claim, event, outcome.paymentRequestId(), keys);
        return outcome;
    }
}
