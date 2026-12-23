package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.TraceService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** User confirmation authorizes one already assessed proposal, never a new amount or a new grant. */
@Service
public record PaymentConfirmation(
        TaskRepository tasks,
        ExternalProcurement external,
        IntakeStore store,
        EvidenceRepository events,
        SettlementStore observations,
        AuthorizationRepository auth,
        TraceService traces,
        IntakeProtocol protocol,
        UserEvidence users,
        TransactionTemplate tx) {
    public Optional<Object> issue(UUID requestId, String user) {
        var target = tasks.target(requestId, user, true);
        if (!external.external(target.taskId(), user)) return Optional.empty();
        return Optional.of(tx.execute(_ -> {
            var task = tasks.lock(target.taskId(), user);
            var list = external.checked(task);
            var request = list.get(Math.toIntExact(target.eventNo()) - 1);
            require(request.id().equals(requestId)
                    && request.eventType() == EXEC_REQ
                    && "PAY".equals(request.action()));
            require(observations.conflicts(task.id()).isEmpty());
            for (var result : observations.results(task.id()))
                if (result.requestId().equals(requestId))
                    return Map.of("completed", true, "executionId", result.executionId());
            int version = request.authorizationVersion();
            var grant = list.reversed().stream()
                    .filter(e -> e.eventType() == AUTHORIZE)
                    .findFirst()
                    .orElseThrow();
            require(grant.authorizationId().equals(request.authorizationId())
                    && auth.live(task.id(), version)
                    && list.stream()
                            .noneMatch(e -> e.eventType() == REVOKE
                                    && grant.authorizationId().equals(e.authorizationId())));
            var snapshot = traces.snapshot(task, requestId, target.eventNo());
            require(snapshot.trusted()
                    && snapshot.report().businessCompleteness()
                    && traces.assess(task, snapshot.report()).decision() == Verdict.ALLOW
                    && snapshot.full().executionConflicts.isEmpty());
            var prior = Permit.current(list);
            long now = System.currentTimeMillis();
            if (prior.eventType() == PAYMENT_CONFIRM) {
                require(requestId.equals(prior.parentEventId()));
                if (now < Long.parseLong(prior.input().get("mandateExpires"))) {
                    var raw = store.mandates(task.id()).stream()
                            .filter(m -> m.eventId().equals(prior.id()))
                            .findFirst()
                            .orElseThrow()
                            .envelope();
                    return ExternalProcurement.response(Permit.verify(protocol, prior, raw), raw);
                }
            }
            var permit = new Permit(
                    UUID.randomUUID(),
                    task.id(),
                    grant.authorizationId(),
                    version,
                    "PAYMENT",
                    requestId.toString(),
                    grant.input().get("scenario"),
                    now + 60000,
                    grant.output().get("required"),
                    "PURCHASE_PRODUCT");
            var bytes = permit.issue(protocol, request.output());
            var confirmed = users.payment(
                    task,
                    list,
                    request,
                    Map.of(
                            "mandateId",
                            permit.mandateId().toString(),
                            "mandateDigest",
                            Canonical.sha256(bytes),
                            "mandateExpires",
                            Long.toString(permit.expiresAt()),
                            "requestHash",
                            request.requestHash(),
                            "target",
                            requestId.toString(),
                            "required",
                            permit.required(),
                            "scenario",
                            permit.scenario()));
            store.issue(confirmed, permit, bytes);
            ExternalBounds.user(events, confirmed);
            return ExternalProcurement.response(permit, bytes);
        }));
    }
}
