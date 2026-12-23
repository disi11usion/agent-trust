package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import java.util.*;

/** Shared signed wire format for roles other than merchant-backed catalog search. */
record RoleWire(
        int version,
        UUID taskId,
        UUID rootEventId,
        UUID startEventId,
        String startHash,
        UUID attemptId,
        UUID delegationId,
        UUID authorizationId,
        int authorizationVersion,
        String agentId,
        String action,
        String tool,
        List<Map<String, String>> parameters,
        String requestDigest,
        long issuedAt,
        long expiresAt,
        String fixture) {

    record Result(String error, Map<String, String> content, Map<String, String> proof) {}

    static String digest(List<Map<String, String>> values) {
        return Canonical.sha256(Envelope.JSON.writeValueAsBytes(
                values.stream().map(TreeMap::new).toList()));
    }

    static RoleWire from(Evidence start, List<Map<String, String>> values, long deadline) {
        return new RoleWire(
                3,
                start.taskId(),
                start.rootEventId(),
                start.id(),
                start.eventHash(),
                start.attemptId(),
                start.delegationId(),
                start.authorizationId(),
                start.authorizationVersion(),
                start.agentId(),
                start.action(),
                start.input().getOrDefault("tool", "role"),
                values,
                digest(values),
                deadline - 2000,
                deadline,
                start.input().get("roleFixture"));
    }

    record Response(
            int version,
            String ticketDigest,
            UUID attemptId,
            String agentId,
            Map<String, String> content,
            long completedAt) {}

    static Result check(
            Evidence start, ExchangeRepository.Row row, byte[] response, PlatformKeys platform, AgentKeys keys) {
        var env = Envelope.JSON.readValue(row.ticket(), Envelope.class);
        var raw = env.bytes();
        require(platform.verifyTicket(env.keyId(), raw, env.signature()));
        var ticket = Envelope.JSON.readValue(raw, RoleWire.class);
        require(ticket.equals(from(start, ticket.parameters, ticket.expiresAt))
                && ticket.requestDigest.equals(start.input().get("roleDigest")));
        var proof = new HashMap<String, String>();
        proof.put("roleTicketDigest", Canonical.sha256(raw));
        if (response == null) return new Result("RESULT_UNKNOWN", Map.of(), proof);
        proof.put("roleEnvelopeDigest", Canonical.sha256(response));
        try {
            var signed = Envelope.JSON.readValue(response, Envelope.class);
            var key = keys.get(ticket.agentId, signed.keyId());
            require(key != null);
            proof.put("roleKeyId", signed.keyId());
            var result = Envelope.JSON.readValue(signed.open("agent-result", key), Response.class);
            require(result.version == 3
                    && ticket.attemptId.equals(result.attemptId)
                    && ticket.agentId.equals(result.agentId)
                    && proof.get("roleTicketDigest").equals(result.ticketDigest)
                    && result.completedAt >= ticket.issuedAt
                    && result.completedAt < ticket.expiresAt);
            var content = Map.copyOf(result.content);
            var error = RoleContract.error(ticket, content);
            proof.put("roleOutputDigest", digest(List.of(content)));
            return new Result(error, content, proof);
        } catch (RuntimeException invalid) {
            return new Result("INVALID_AGENT_RESULT", Map.of(), proof);
        }
    }

    static boolean verify(
            EvidenceGraph graph, Map<UUID, ExchangeRepository.Row> rows, PlatformKeys platform, AgentKeys keys) {
        var checked = new HashMap<UUID, Result>();
        for (var e : graph.timeline) {
            if ((e.eventType() == ACCEPT || e.eventType() == RETRY) && e.input().containsKey("roleDigest")) {
                var row = rows.get(e.attemptId());
                checked.put(e.id(), check(e, row, row.response(), platform, keys));
            }
            if (e.parentEventId() == null || e.eventType() == REVOKE) continue;
            var result = checked.get(e.parentEventId());
            if (result == null) {
                if (e.input().containsKey("roleTicketDigest")) return false;
                continue;
            }
            if (e.eventType() == INGEST && e.sourceType() == Evidence.Source.EXTERNAL_UNTRUSTED) continue;
            if (!e.input().entrySet().containsAll(result.proof().entrySet())) return false;
            if (result.error() != null) {
                if (e.eventType() != FAILURE
                        || !result.error().equals(e.output().get("error"))) return false;
            } else if (!RoleContract.matches(e, result.content(), graph)) return false;
        }
        return true;
    }
}
