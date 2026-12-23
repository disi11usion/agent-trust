package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.*;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.*;
import com.agenttrust.trace.TraceService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** User-side writes only. Routing is pinned to the stored root, never to a confirmation parameter. */
@Service
public record ExternalMandates(
        TaskRepository tasks,
        AuthorizationRepository auth,
        com.agenttrust.domain.DomainRegistry domains,
        UserEvidence users,
        EvidenceRepository events,
        EvidenceVerifier verifier,
        IntakeProtocol protocol,
        IntakeStore store,
        TraceService traces,
        PlatformKeys keys,
        TransactionTemplate tx) {
    public record Issued(UUID taskId, int version, long expiresAt, String mandate) {}

    public static org.springframework.web.server.ResponseStatusException retired() {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "RULES_CHANGED");
    }

    List<Evidence> checked(Task task) {
        var list = events.events(task.id(), Long.MAX_VALUE);
        var root = list.getFirst();
        if (!root.supportsSettlement()) throw retired();
        var domain = domains.of(task);
        require(domain.reviewRules(root).equals(root.output().get("rulesVersion"))
                && task.userId().equals(root.output().get("user"))
                && task.originalRequest().equals(root.output().get("request"))
                && verifier.verify(
                                new EvidenceGraph(task.id(), root.id(), list, events.edges(task.id(), Long.MAX_VALUE)),
                                domain.id())
                        .trusted());
        return new ArrayList<>(list);
    }

    public Issued confirm(UUID id, String user, int version, String inputs) {
        keys.requireSigner();
        return tx.execute(_ -> {
            var task = tasks.lock(id, user);
            var list = checked(task);
            require(version == 1);
            var domain = domains.of(task);
            if (domain instanceof ProcurementDomain) {
                Scenario.validate(
                        inputs, PurchaseIntent.parse(task.originalRequest()).type());
            } else if (!Set.of("STANDARD", "OMIT_LAST_ATTENDEE", "LATE_SLOT", "NO_COMMON_SLOT", "INVALID_CALENDAR")
                    .contains(inputs))
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Unknown inputs");
            var intent = domain.intent(task.originalRequest());
            if (list.size() > 1) return replay(list, version, inputs, "", "");
            require(task.status() == TaskStatus.PENDING_CONFIRMATION
                    && tasks.fresh(list.getFirst().occurredAt())
                    && auth.matchesIntent(id, version, intent));
            tasks.transition(task, TaskStatus.AUTHORIZED);
            return issue(task, list, 1, intent, inputs, null);
        });
    }

    public Issued approve(UUID id, String user, int version, UUID request, String hash) {
        keys.requireSigner();
        return tx.execute(_ -> {
            var task = tasks.lock(id, user);
            var list = checked(task);
            var domain = domains.of(task);
            require(domain instanceof ProcurementDomain && version == 2 && list.size() > 2);
            var tail = list.getLast();
            var initial = list.get(1);
            String scenario = initial.input().get("scenario");
            if (tail.authorizationVersion() == version)
                return replay(list, version, scenario, request.toString(), hash);
            // A registered result and its matching ACK may both arrive after RUN_END.
            var ends = list.stream()
                    .filter(e -> e.eventType() == RUN_END
                            && initial.authorizationId().equals(e.authorizationId()))
                    .toList();
            require(ends.size() == 1
                    && "COMPLETED".equals(ends.getFirst().output().get("status"))
                    && tail.authorizationVersion() == 1
                    && tail.eventType() != REVOKE
                    && auth.live(id, 1)
                    && ExternalBounds.canReplace(
                            list.size() + 14, initial.output().get("required")));
            require(list.stream()
                    .noneMatch(e -> e.eventType() == VERDICT
                            && "TRUSTED".equals(e.output().get("value"))));
            var target = tasks.target(request, user, true);
            require(target.taskId().equals(id));
            var review = traces.review(task, traces.snapshot(task, request, target.eventNo()));
            var report = review.report();
            require(report.integrity().trusted()
                    && report.businessCompleteness()
                    && report.current().eventType() == EXEC_REQ
                    && report.authorization().authorizationVersion() == 1
                    && hash.equals(report.requestHash())
                    && review.historicalAssessment().decision() == Verdict.REQUIRE_APPROVAL
                    && list.stream().filter(e -> e.eventType() == EXEC_REQ).count() == 1);
            var next = domain.approvedIntent(task.originalRequest(), report.current())
                    .orElseThrow();
            require(auth.revoke(id, 1));
            list.add(users.revoke(task, list, "REPLACED"));
            auth.appendIntent(id, version, next);
            return issue(task, list, version, next, scenario, report.current());
        });
    }

    public void revoke(UUID id, String user, int version) {
        keys.requireSigner();
        tx.executeWithoutResult(_ -> {
            var task = tasks.lock(id, user);
            var list = checked(task);
            require(list.size() > 1 && list.getLast().authorizationVersion() == version);
            if (list.getLast().eventType() == REVOKE) return;
            require(auth.revoke(id, version));
            var revocation = users.revoke(task, list, "USER_REVOKED");
            ExternalBounds.user(events, revocation);
        });
    }

    private Issued replay(List<Evidence> history, int version, String scenario, String target, String hash) {
        var last = history.getLast();
        require(last.authorizationVersion() == version
                && last.eventType() != REVOKE
                && auth.live(last.taskId(), version));
        var grant = history.stream()
                .filter(e -> e.eventType() == AUTHORIZE && e.authorizationVersion() == version)
                .findFirst()
                .orElseThrow();
        require(scenario.equals(grant.input().get("scenario"))
                && target.equals(grant.input().get("target"))
                && hash.equals(grant.output().getOrDefault("approvedRequestHash", "")));
        var bytes = store.mandates(last.taskId()).stream()
                .filter(s -> s.eventId().equals(grant.id()))
                .findFirst()
                .orElseThrow()
                .envelope();
        return response(Permit.verify(protocol, grant, bytes), bytes);
    }

    private Issued issue(
            Task task, List<Evidence> list, int version, Intent intent, String scenario, Evidence candidate) {
        Grant grant = auth.authorize(task, version, intent);
        var scope = domains.of(task).authorizationScope(task.originalRequest(), intent, grant, candidate);
        var m = new Permit(
                UUID.randomUUID(),
                task.id(),
                grant.id(),
                version,
                version == 1 ? "START" : "APPROVE",
                candidate == null ? "" : candidate.id().toString(),
                scenario,
                System.currentTimeMillis() + 60000,
                scope.getOrDefault("required", scope.get("attendees")),
                intent.type());
        byte[] bytes = m.issue(protocol, intent.type().equals("BOOK_MEETING") ? intent.limits() : Map.of());
        var event = users.authorize(
                task,
                list,
                grant,
                scope,
                Map.of(
                        "mandateId",
                        m.mandateId().toString(),
                        "mandateDigest",
                        Canonical.sha256(bytes),
                        "mandateExpires",
                        Long.toString(m.expiresAt()),
                        "scenario",
                        scenario,
                        "target",
                        m.target()));
        store.issue(event, m, bytes);
        ExternalBounds.user(events, event);
        return response(m, bytes);
    }

    static Issued response(Permit permit, byte[] bytes) {
        return new Issued(
                permit.taskId(),
                permit.authorizationVersion(),
                permit.expiresAt(),
                Base64.getEncoder().encodeToString(bytes));
    }
}
