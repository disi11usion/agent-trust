package com.agenttrust.workflow;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.Intent;
import com.agenttrust.evidence.*;
import com.agenttrust.evidence.ConfirmationRepository.Run;
import com.agenttrust.gateway.CriticalGateway.Outcome;
import com.agenttrust.gateway.ExecutionCheck.Phase;
import com.agenttrust.task.*;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.TraceService;
import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Only deterministic, local mocks may opt in. An independent start is never authority to run a tool. */
@Service
public class ConfirmationRecovery {
    private final TaskWorkflow workflow;
    private final TaskRepository tasks;
    private final ConfirmationRepository runs;
    private final EvidenceRepository store;
    private final CallJournal journal;
    private final PlatformKeys keys;
    private final TraceService traces;
    private final CallHistory calls;

    public ConfirmationRecovery(
            TaskWorkflow workflow,
            TaskRepository tasks,
            ConfirmationRepository runs,
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            TraceService traces,
            CallHistory calls) {
        this.workflow = workflow;
        this.tasks = tasks;
        this.runs = runs;
        this.store = store;
        this.journal = journal;
        this.keys = keys;
        this.traces = traces;
        this.calls = calls;
    }

    /** Explicit recovery cannot initiate a new confirmation or take over a live transaction. */
    @Transactional
    public Outcome recover(UUID id, String user, int version, String inputs, DomainService service) {
        keys.requireSigner();
        var task = tasks.tryRecoveryLock(id, user);
        require(task.domainId().equals(service.domainId()) && runs.find(id).isPresent());
        return service.confirm(id, user, version, inputs);
    }

    @Transactional
    public Outcome run(
            UUID id,
            String user,
            int version,
            String domain,
            String inputs,
            Consumer<Intent> validate,
            Function<TaskWorkflow.Confirmed, Outcome> simulate) {
        keys.requireSigner();
        var task = tasks.lock(id, user);
        require(version == 1 && task.domainId().equals(domain));
        var initial = store.events(id, 1);
        require(initial.size() == 1);
        var root = initial.getFirst();
        var digest = Canonical.hash(
                "mock-confirmation-v1", id, user, domain, root.id(), root.historyHash(), version, inputs);
        var previous = runs.find(id);
        if (previous.isPresent()) {
            var saved = previous.get();
            require(root.id().equals(saved.rootEventId())
                    && digest.equals(saved.fingerprint())
                    && keys.verify(saved.keyId(), digest, saved.signature()));
            if (saved.eventId() != null) return replay(task, saved);
        }
        // After acquiring the lock, an unfinished claim has no live database writer.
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
        var outcome = simulate.apply(confirmed);
        var event = store.events(id, Long.MAX_VALUE).stream()
                .filter(e -> e.id().equals(outcome.eventId()))
                .findFirst()
                .orElseThrow();
        runs.complete(claim, event, outcome.paymentRequestId(), keys);
        return outcome;
    }

    private Outcome replay(Task task, Run run) {
        require(task.status() != TaskStatus.PENDING_CONFIRMATION);
        var event = store.events(task.id(), Long.MAX_VALUE).stream()
                .filter(e -> e.id().equals(run.eventId()))
                .findFirst()
                .orElse(null);
        require(event != null
                && keys.verify(
                        run.resultKey(),
                        run.resultDigest(event, run.followUp(), run.resultKey()),
                        run.resultSignature()));
        var snapshot = traces.snapshot(task, event.id(), event.eventNo());
        require(snapshot.trusted()
                && task.originalRequest()
                        .equals(snapshot.report().root().output().get("request")));
        if (event.eventType() != Evidence.Kind.EXEC_REQ) {
            require(run.followUp() == null
                    && task.status()
                            == (event.eventType() == Evidence.Kind.FAILURE ? TaskStatus.FAILED : TaskStatus.COMPLETED));
            return new Outcome(task.id(), event.id(), null, null, null, true);
        }
        var review = traces.review(task, snapshot);
        var assessment = review.historicalAssessment();
        var phase = switch (assessment.decision()) {
            case ALLOW -> Phase.COMMITTED;
            case REQUIRE_APPROVAL -> Phase.WAITING_APPROVAL;
            case DENY -> Phase.BLOCKED;
        };
        require(review.execution().status() == phase
                && review.recordedDecisionStatus().equals("VERIFIED")
                && review.recordedDecision().decision() == assessment.decision()
                && review.recordedDecision().reasonCode().equals(assessment.reasonCode()));
        if (run.followUp() != null) require(snapshot.full().nodes.containsKey(run.followUp()));
        return new Outcome(
                task.id(),
                event.id(),
                assessment,
                run.followUp(),
                run.followUp() == null ? review.execution().resource() : null,
                true);
    }
}
