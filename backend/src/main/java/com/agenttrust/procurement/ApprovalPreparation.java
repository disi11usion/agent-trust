package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.ConfirmationRecovery;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
record ApprovalPreparation(
        TaskRepository tasks,
        AuthorizationRepository authorizations,
        EvidenceRepository evidence,
        ProcurementDomain domain,
        CallJournal journal,
        PlatformKeys keys,
        TraceService traces,
        ConfirmationRecovery recovery) {
    record Prepared(Scenario scenario, TaskWorkflow.Confirmed confirmed) {}

    Prepared prepare(Task task, int version, UUID eventId, String requestHash) {

        var id = task.id();
        var user = task.userId();
        boolean resume = task.status() == TaskStatus.AUTHORIZED;
        require(task.domainId().equals(ProcurementDomain.ID)
                && (resume || task.status() == TaskStatus.WAITING_APPROVAL)
                && version == 2);
        var target = tasks.target(eventId, user);
        require(target.taskId().equals(id));
        var snapshot = traces.executionSnapshot(task, eventId, target.eventNo());
        require(snapshot.trusted());
        var review = traces.review(task, snapshot);
        var report = review.report();
        require(id.equals(report.taskId())
                && (resume || review.authorizationActiveNow())
                && report.current().authorizationVersion() == version - 1
                && report.requestHash().equals(requestHash)
                && review.historicalAssessment().decision() == Verdict.REQUIRE_APPROVAL
                && review.recordedDecisionStatus().equals("VERIFIED")
                && review.execution().status() == ExecutionCheck.Phase.WAITING_APPROVAL
                && review.recordedDecision().decision() == Verdict.REQUIRE_APPROVAL);
        var events = snapshot.full().timeline;
        var verdict = events.get(Math.toIntExact(target.eventNo()));
        require(resume || verdict == events.getLast());
        require(verdict.eventType() == VERDICT
                && eventId.equals(verdict.parentEventId())
                && review.recordedDecision()
                        .id()
                        .toString()
                        .equals(verdict.output().get("decisionId")));
        var inputs = Scenario.valueOf(verdict.output().get("inputs"));
        var candidate = report.current();
        var intent = domain.approvedIntent(task.originalRequest(), candidate).orElseThrow();
        if (resume) {
            int replacementIndex = Math.toIntExact(target.eventNo()) + 2;
            require(events.size() > replacementIndex);
            var grant = events.get(replacementIndex);
            require(grant.eventType() == AUTHORIZE
                    && grant.authorizationVersion() == 2
                    && requestHash.equals(grant.output().get("approvedRequestHash")));
            return new Prepared(inputs, null);
        }
        recovery.requireHeldResult(task, events, inputs.name());
        require(authorizations.live(id, version - 1));
        require(authorizations.revoke(id, version - 1));
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events);
        writer.gateway(REVOKE, verdict, Map.of("user", user, "reason", "REPLACED"));
        authorizations.appendIntent(id, version, intent);
        var replacement = authorizations.authorize(task, version, intent);
        var grant = writer.authorize(
                replacement.id(),
                replacement.version(),
                domain.authorizationScope(task.originalRequest(), intent, replacement, candidate));

        return new Prepared(inputs, new TaskWorkflow.Confirmed(task, intent, writer, grant));
    }
}
