package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.*;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskStatus;
import java.util.*;
import org.springframework.stereotype.Component;

/** Replay verifies recorded facts without running today's intent parser, lineage or policy. */
@Component
public record RecordedOutcome(
        EvidenceRepository evidence,
        EvidenceVerifier verifier,
        DecisionRepository decisions,
        DomainRegistry domains,
        AuthorizationRepository grants) {

    public CriticalGateway.Outcome payment(Task task, UUID id) {
        var graph = verified(task, id);
        var request = graph.nodes.get(id);
        var executor = domains.of(task).executor();
        require(request.eventType() == EXEC_REQ
                && domains.of(task).sideEffectActions().contains(request.action())
                && executor.stage(request.action()) == Executor.Stage.FOLLOW_UP);
        return read(task, graph, request, null);
    }

    public CriticalGateway.Outcome confirmation(Task task, ConfirmationRepository.Run run, PlatformKeys keys) {
        require(task.status() != TaskStatus.PENDING_CONFIRMATION);
        var graph = verified(task, run.eventId());
        var event = graph.nodes.get(run.eventId());
        require(keys.verify(
                run.resultKey(), run.resultDigest(event, run.followUp(), run.resultKey()), run.resultSignature()));
        if (run.followUp() != null) {
            var next = graph.nodes.get(run.followUp());
            require(next != null
                    && next.eventType() == EXEC_REQ
                    && next.eventNo() > event.eventNo()
                    && Objects.equals(next.authorizationId(), event.authorizationId()));
        }
        return read(task, graph, event, run.followUp());
    }

    /** Reconcile a committed inline action before publishing a separately received follow-up request. */
    public CriticalGateway.Outcome committedInline(Task task, UUID id, UUID followUp) {
        var graph = verified(task, id);
        var event = graph.nodes.get(id);
        require(task.status() == TaskStatus.AUTHORIZED
                && event.eventType() == EXEC_REQ
                && domains.of(task).executor().stage(event.action()) == Executor.Stage.INLINE);
        var original = read(task, graph, event, followUp);
        require(original.assessment().decision() == Verdict.ALLOW);
        return new CriticalGateway.Outcome(task.id(), id, original.assessment(), followUp, original.receipt(), false);
    }

    private EvidenceGraph verified(Task task, UUID id) {
        var graph = new EvidenceGraph(
                task.id(), id, evidence.events(task.id(), Long.MAX_VALUE), evidence.edges(task.id(), Long.MAX_VALUE));
        require(verifier.verify(graph, task.domainId()).trusted());
        var root = graph.timeline.getFirst().output();
        require(task.userId().equals(root.get("user")) && task.originalRequest().equals(root.get("request")));
        for (var event : graph.timeline) {
            if (event.eventType() != AUTHORIZE) continue;
            var grant = grants.grant(task.id(), event.authorizationVersion());
            var intent = domains.of(task).recordedIntent(event);
            require(grant.id().equals(event.authorizationId())
                    && grant.intentVersion() == grant.version()
                    && event.output()
                            .entrySet()
                            .containsAll(grant.baseSnapshot().entrySet())
                    && grant.limits().equals(intent.limits())
                    && grants.matchesIntent(task.id(), grant.version(), intent));
        }
        return graph;
    }

    private CriticalGateway.Outcome read(Task task, EvidenceGraph graph, Evidence event, UUID next) {
        var records = decisions.decisions(task.id());
        var check = domains.reconcile(task, graph, event.id(), records);
        if (event.eventType() != EXEC_REQ) {
            require(next == null
                    && check.gaps().isEmpty()
                    && records.isEmpty()
                    // Parallel lookups may record siblings after the failure selected by the signed run.
                    && graph.timeline.stream().noneMatch(e -> e.eventType() == EXEC_REQ)
                    && (event.eventType() == FAILURE && task.status() == TaskStatus.FAILED
                            || event.eventType() == RETURN && task.status() == TaskStatus.COMPLETED));
            return new CriticalGateway.Outcome(task.id(), event.id(), null, null, null, true);
        }
        var decision = records.stream()
                .filter(d -> event.id().equals(d.eventId()))
                .findFirst()
                .orElse(null);
        require(decision != null
                && check.status()
                        == switch (decision.decision()) {
                            case ALLOW -> ExecutionCheck.Phase.COMMITTED;
                            case REQUIRE_APPROVAL -> ExecutionCheck.Phase.WAITING_APPROVAL;
                            case DENY -> ExecutionCheck.Phase.BLOCKED;
                        });
        if (domains.of(task).executor().stage(event.action()) == Executor.Stage.FOLLOW_UP) {
            require(check.status() == ExecutionCheck.Phase.COMMITTED
                    && graph.timeline.getLast().id().equals(check.resultId()));
        }
        var assessment = decision.original(graph.nodes.get(check.verdictId()));
        return new CriticalGateway.Outcome(
                task.id(), event.id(), assessment, next, next == null ? check.resource() : null, true);
    }
}
