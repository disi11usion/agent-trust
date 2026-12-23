package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.*;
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
        com.agenttrust.domain.DomainRegistry domains) {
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
        var domain = domains.of(store.lock(task));
        var list = events.events(task, Long.MAX_VALUE);
        check(
                list.size() >= 2
                        && list.getFirst().schemaVersion() == Evidence.EXTERNAL
                        && list.get(1).eventType() == AUTHORIZE,
                403,
                "FLOW");
        var graph = new EvidenceGraph(task, list.getLast().id(), list, events.edges(task, Long.MAX_VALUE));
        check(verifier.verify(graph, domain.id()).trusted(), 409, "HISTORY");
        var grant = list.reversed().stream()
                .filter(e -> e.eventType() == AUTHORIZE)
                .findFirst()
                .orElseThrow();
        var run = Permit.current(list);
        var mandate = Permit.id(run);
        check(!Permit.managed(list.getFirst()) || Permit.settlement(list.getFirst()), 409, "RULES_CHANGED");
        int version = grant.authorizationVersion();
        var current = list.stream()
                .filter(e -> grant.authorizationId().equals(e.authorizationId()))
                .toList();
        check(
                authorizations.live(task, version) && current.stream().noneMatch(e -> e.eventType() == REVOKE),
                410,
                "REVOKED");
        new GrantScope(authorizations, domain).verify(graph, grant);
        var attempt = message.attemptId();
        var all = store.rows(task);
        check(
                all.stream()
                        .noneMatch(r -> r.authorizationVersion() != version
                                && r.attemptId().equals(attempt)
                                && !attempt.equals(task)),
                410,
                "REVOKED");
        var rows = all.stream()
                .filter(r -> r.authorizationVersion() == version && Objects.equals(mandate, r.mandateId()))
                .toList();
        long now = System.currentTimeMillis();
        if (Permit.managed(list.getFirst())) {
            check(now < Long.parseLong(run.input().get("mandateExpires")), 410, "EXPIRED");
            if (message instanceof Intent i
                    && i.mandate() != null
                    && i.mandate().isString()) {
                var digest =
                        Canonical.sha256(Base64.getDecoder().decode(i.mandate().asString()));
                check(
                        list.stream()
                                .noneMatch(e -> e.eventType() == AUTHORIZE
                                        && e != grant
                                        && digest.equals(e.input().get("mandateDigest"))),
                        410,
                        "REVOKED");
            }
            if (message instanceof Ending end) {
                check(grant.authorizationId().equals(end.authorizationId()), 410, "REVOKED");
                check(end.mandateId() != null, 403, "MANDATE");
                check(end.mandateId().equals(mandate), 409, "MANDATE");
            }
        }
        IntakeProofs.Binding binding = null;
        for (var row : rows)
            if (row.attemptId().equals(attempt) && row.kind().equals("call-intent"))
                binding = proofs.binding(graph, row);
        if (message instanceof Result || message instanceof Ack) {
            check(
                    binding != null
                            && !Set.of("Merchant", "Calendar")
                                    .contains(binding.ticket().callee()),
                    403,
                    "TICKET");
            check(
                    (message instanceof Ack
                                    ? ORCHESTRATOR
                                    : AgentKeys.identity(binding.ticket().callee()))
                            .equals(signed.actor()),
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
        var writer = new IntakeWriter(
                events, platform, domain.evidenceProfile(), graph, attempt, signed.actor(), signed.digest());
        Evidence event;
        byte[] answer = Envelope.JSON.writeValueAsBytes(Map.of("accepted", true));
        switch (message) {
            case Intent i -> {
                check(
                        !attempt.equals(task)
                                && rows.stream().noneMatch(r -> r.kind().equals("run-end")),
                        409,
                        "ENDED");
                var registration = new Registration(graph, grant, domain, protocol, writer).issue(i, now, run);
                event = registration.start();
                answer = DispatchWire.sign(protocol, list.getFirst(), registration.ticket(), i, mandate);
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
            case Ending end -> {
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
        ExternalBounds.message(events, event, list.getFirst());
        store.save(signed, mandate, version, event.id(), answer);
        return answer;
    }
}
