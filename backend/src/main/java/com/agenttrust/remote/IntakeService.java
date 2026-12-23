package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.*;
import com.agenttrust.procurement.ProcurementDomain;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
record IntakeService(
        IntakeStore store,
        IntakeProtocol protocol,
        IntakeProofs proofs,
        TransactionTemplate tx,
        EvidenceRepository events,
        EvidenceVerifier verifier,
        AuthorizationRepository authorizations,
        PlatformKeys platform,
        ProcurementDomain domain) {
    record Response(int status, byte[] body) {}

    Response receive(String kind, byte[] raw) {
        try {
            var signed = protocol.read(kind, raw);
            check(signed.message() instanceof Result || ORCHESTRATOR.equals(signed.actor()), 403, "IDENTITY");
            return new Response(200, tx.execute(_ -> append(signed)));
        } catch (Reject denied) {
            return rejected(kind, raw, denied);
        } catch (IllegalArgumentException | NullPointerException | tools.jackson.core.JacksonException malformed) {
            return rejected(kind, raw, new Reject(400, "MALFORMED"));
        }
    }

    private Response rejected(String kind, byte[] raw, Reject denied) {
        // The failed append has rolled back before the audit insert borrows a connection.
        store.reject(kind, raw, denied.getMessage());
        return new Response(denied.status, Envelope.JSON.writeValueAsBytes(Map.of("reason", denied.getMessage())));
    }

    private byte[] append(Signed signed) {
        var message = signed.message();
        var task = message.taskId();
        check(store.lock(task), 403, "TASK");
        var list = events.events(task, Long.MAX_VALUE);
        check(
                list.size() >= 2
                        && list.getFirst().schemaVersion() == Evidence.EXTERNAL
                        && list.get(1).eventType() == AUTHORIZE,
                403,
                "FLOW");
        var graph = new EvidenceGraph(task, list.getLast().id(), list, events.edges(task, Long.MAX_VALUE));
        check(verifier.verify(graph, domain.id()).trusted(), 409, "HISTORY");
        var grant = list.get(1);
        var version = grant.authorizationVersion();
        check(
                authorizations.live(task, version) && list.stream().noneMatch(e -> e.eventType() == REVOKE),
                410,
                "REVOKED");
        var stored = authorizations.grant(task, version);
        var root = list.getFirst().output();
        var intent = domain.intent(root.get("request"));
        check(
                stored.userId().equals(root.get("user"))
                        && stored.id().equals(grant.authorizationId())
                        && stored.limits().equals(intent.limits())
                        && stored.actions().equals(String.join(",", intent.actions()))
                        && authorizations.matchesIntent(task, version, intent)
                        && grant.output().equals(domain.authorizationScope(root.get("request"), intent, stored, null)),
                403,
                "GRANT");
        var attempt = message.attemptId();
        var rows = store.rows(task);
        long now = System.currentTimeMillis();
        IntakeProofs.Binding binding = null;
        for (var row : rows)
            if (row.attemptId().equals(attempt) && row.kind().equals("call-intent"))
                binding = proofs.binding(graph, row);
        if (message instanceof Result || message instanceof Ack) {
            check(binding != null, 403, "TICKET");
            check(
                    (message instanceof Ack ? ORCHESTRATOR : binding.ticket().callee()).equals(signed.actor()),
                    403,
                    "IDENTITY");
            check(
                    binding.digest()
                            .equals(message instanceof Ack a ? a.ticketDigest() : ((Result) message).ticketDigest()),
                    403,
                    "TICKET");
        }
        if (binding != null) check(now < binding.ticket().expiresAt(), 410, "EXPIRED");
        for (var row : rows)
            if (row.attemptId().equals(attempt) && row.kind().equals(signed.kind())) {
                check(Arrays.equals(row.rawBody(), signed.raw()), 409, "CONFLICT");
                return row.response();
            }
        check(
                list.size() + (message instanceof Intent || message instanceof Result ? 2 : 1) <= 256,
                429,
                "EVENT_LIMIT");
        var writer = new IntakeWriter(
                events, platform, domain.evidenceProfile(), graph, attempt, signed.actor(), signed.digest());
        Evidence event;
        byte[] answer = Envelope.JSON.writeValueAsBytes(Map.of("accepted", true));
        switch (message) {
            case Intent i -> {
                check(!attempt.equals(task) && list.stream().noneMatch(e -> e.eventType() == RUN_END), 409, "ENDED");
                var registration = new Registration(graph, grant, domain, protocol, writer).issue(i, now);
                event = registration.start();
                answer = protocol.sign("call-ticket", registration.ticket());
            }
            case Result r -> {
                event = new ReportedResult(graph, protocol, writer).record(r, binding.start(), binding.ticket(), now);
                answer = protocol.sign(
                        "result-receipt",
                        new Receipt(task, attempt, r.ticketDigest(), event.id(), event.eventHash(), signed.digest()));
            }
            case Ack ack -> {
                valid(ack.resultDigest().matches("[0-9a-f]{64}"));
                event = writer.write(
                        ACK,
                        signed.actor(),
                        binding.start(),
                        null,
                        binding.ticket().action(),
                        Map.of(),
                        Map.of("resultDigest", ack.resultDigest()),
                        AGENT_GENERATED,
                        List.of());
            }
            case RunEnd end -> {
                check(grant.authorizationId().equals(end.authorizationId()), 403, "GRANT");
                valid(Set.of("COMPLETED", "FAILED").contains(end.status())
                        && validText(end.reason())
                        && end.reason().length() <= 512);
                event = writer.write(
                        RUN_END,
                        signed.actor(),
                        grant,
                        null,
                        "END",
                        Map.of(),
                        Map.of("status", end.status(), "reason", end.reason()),
                        AGENT_GENERATED,
                        List.of());
            }
        }
        store.save(signed, event.id(), answer);
        return answer;
    }
}
