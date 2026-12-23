package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.SettlementWire.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.TraceService;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Called under the task lock. Never invokes the internal execution gateway. */
@Component
record ConclusionIssuer(
        IntakeStore intake,
        SettlementStore store,
        IntakeProofs proofs,
        IntakeProtocol protocol,
        TaskRepository tasks,
        AuthorizationRepository auth,
        EvidenceRepository events,
        TraceService traces,
        com.agenttrust.domain.DomainRegistry domains,
        EvidenceVerifier verifier) {
    record Decision(String value, String reason) {}

    IntakeService.Response issue(Query q, byte[] raw, String signer) {
        UUID task = q.taskId();
        var domain = domains.of(intake.lock(task));
        var actor = domain instanceof com.agenttrust.scheduling.SchedulingDomain ? "Calendar" : "Merchant";
        check(actor.equals(signer), 403, "IDENTITY");
        var original = intake.rows(task).stream()
                .filter(r -> r.kind().equals("call-intent") && r.attemptId().equals(q.attemptId()))
                .findFirst()
                .orElseThrow(() -> new Reject(403, "TICKET"));
        var saved = store.verdicts(task).stream()
                .filter(r -> r.attemptId().equals(q.attemptId()))
                .toList();
        var cached = saved.stream()
                .filter(r -> r.nonce().equals(q.nonce()))
                .findFirst()
                .orElse(null);
        var denied = new DetachedDenial(protocol, intake, store);
        if (cached != null) {
            check(Arrays.equals(cached.queryBody(), raw), 409, "NONCE_CONFLICT");
            if (denied.validReplay(cached, q)) return new IntakeService.Response(200, cached.response());
        } else check(saved.size() < 3, 429, "QUERY_LIMIT");
        var list = events.events(task, Long.MAX_VALUE);
        check(list.getFirst().supportsSettlement(), 403, "FLOW");
        var graph = new EvidenceGraph(task, list.getLast().id(), list, events.edges(task, Long.MAX_VALUE));
        var request = graph.nodes.get(q.requestId());
        if (!verifier.verify(graph, domain.id()).trusted() || cached != null && cached.eventId() == null) {
            return new IntakeService.Response(
                    200,
                    denied.reject(
                            q,
                            raw,
                            graph.nodes.get(original.eventId()),
                            request,
                            list.getLast().historyHash(),
                            cached != null));
        }
        if (cached != null) return new IntakeService.Response(200, cached.response());
        var binding = proofs.binding(graph, original);
        var t = binding.ticket();
        check(
                request != null
                        && actor.equals(t.callee())
                        && q.ticketDigest().equals(binding.digest())
                        && t.requestDigest().equals(q.requestDigest())
                        && q.requestId()
                                .toString()
                                .equals(binding.start().input().get("requestId"))
                        && q.nonce() != null
                        && !q.nonce().equals(new UUID(0, 0)),
                403,
                "BINDING");
        var grant = list.reversed().stream()
                .filter(e -> e.eventType() == AUTHORIZE)
                .findFirst()
                .orElseThrow();
        var decision = evaluate(q, graph, grant, request, binding, original, domain);
        long now = System.currentTimeMillis();
        long until = Math.min(t.expiresAt(), now + 2000);
        if (until <= now) throw new Reject(410, "EXPIRED");
        String history = list.getLast().historyHash();
        var c = new Conclusion(
                task,
                q.attemptId(),
                q.requestId(),
                q.ticketDigest(),
                q.requestDigest(),
                t.authorizationId(),
                t.authorizationVersion(),
                t.action(),
                q.nonce(),
                UUID.randomUUID(),
                decision.value(),
                decision.reason(),
                history,
                now,
                until);
        byte[] answer = protocol.sign("conclusion", c);
        UUID event = null;
        if (!grant.authorizationId().equals(t.authorizationId())
                || decision.reason().equals("UNTRUSTED_EVIDENCE")) {
            intake.reject("conclusion-request", raw, decision.reason());
        } else {
            var writer = new IntakeWriter(
                    events, protocol.platform(), domain.evidenceProfile(), graph, q.attemptId(), actor, sha256(raw));
            var verdict = writer.write(
                    VERDICT,
                    "Platform",
                    request,
                    null,
                    request.action(),
                    Map.of("registration", binding.start().id().toString(), "ticketDigest", q.ticketDigest()),
                    Map.of(
                            "decisionId",
                            c.conclusionId().toString(),
                            "value",
                            c.value(),
                            "reasonCode",
                            c.reasonCode(),
                            "conclusionId",
                            c.conclusionId().toString(),
                            "conclusionDigest",
                            sha256(answer),
                            "issuedAt",
                            Long.toString(now),
                            "expiresAt",
                            Long.toString(until)),
                    Evidence.Source.TRUSTED_PLATFORM,
                    List.of());
            ExternalBounds.message(events, verdict, list.getFirst());
            event = verdict.id();
        }
        store.save(c, raw, answer, event);
        return new IntakeService.Response(200, answer);
    }

    private Decision evaluate(
            Query q,
            EvidenceGraph graph,
            Evidence grant,
            Evidence request,
            IntakeProofs.Binding binding,
            IntakeStore.Row row,
            com.agenttrust.domain.ActionDomain domain) {
        var ticket = binding.ticket();
        SettlementProofs.bind(q, binding, request);
        if (!grant.authorizationId().equals(ticket.authorizationId())
                || !auth.live(graph.taskId, ticket.authorizationVersion())
                || graph.timeline.stream()
                        .anyMatch(e -> e.eventType() == REVOKE
                                && grant.authorizationId().equals(e.authorizationId())))
            return new Decision("DEVIATION", "REVOKED");
        if (!graph.executionConflicts.isEmpty()) return new Decision("DEVIATION", "EXECUTION_CONFLICT");
        var run = Permit.current(graph.timeline);
        if (!row.mandateId().equals(Permit.id(run))
                || graph.timeline.stream()
                        .anyMatch(
                                e -> e.eventType() == RUN_END && row.mandateId().equals(e.attemptId())))
            return new Decision("DEVIATION", "ENDED");
        if (!ticket.requestDigest().equals(RoleWire.digest(List.of(request.output()))))
            return new Decision("DEVIATION", "PARAMETER_DRIFT");
        try {
            new GrantScope(auth, domain).verify(graph, grant);
            var task = tasks.anchoredTask(graph.taskId).orElseThrow();
            var snapshot = traces.snapshot(task, request.id(), request.eventNo());
            var report = snapshot.report();
            if (!snapshot.trusted() || !report.integrity().trusted())
                return new Decision("DEVIATION", "UNTRUSTED_EVIDENCE");
            var a = traces.assess(task, report);
            if (a.decision() == Verdict.ALLOW && com.agenttrust.trace.CallEvidence.incomplete(graph, grant, request))
                return new Decision("INCOMPLETE", "INCOMPLETE");
            if (a.decision() == Verdict.REQUIRE_APPROVAL) return new Decision("NEEDS_APPROVAL", a.reasonCode());
            if (!ticket.inScope())
                return new Decision("DEVIATION", a.decision() == Verdict.ALLOW ? "NOT_AUTHORIZED" : a.reasonCode());
            if (!report.businessCompleteness()) return new Decision("INCOMPLETE", a.reasonCode());
            if (a.decision() != Verdict.ALLOW) return new Decision("DEVIATION", a.reasonCode());
            return new Decision("TRUSTED", a.reasonCode());
        } catch (Reject | ResponseStatusException invalid) {
            return new Decision("DEVIATION", "UNTRUSTED_EVIDENCE");
        }
    }
}
