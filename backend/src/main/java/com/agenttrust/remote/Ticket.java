package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.util.*;

public record Ticket(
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
        Parameters parameters,
        String requestDigest,
        long issuedAt,
        long expiresAt,
        Fixture fixture) {
    public record Parameters(UUID planId, String merchantId, String productId) {}

    public record Fixture(String scenario, boolean probe, boolean retry) {}

    public static boolean remote(Evidence e) {
        return "remote".equals(e.input().get("transport"));
    }

    static Ticket from(int version, Evidence e, long deadline, String scenario, boolean probe) {
        var input = e.input();
        return new Ticket(
                version,
                e.taskId(),
                e.rootEventId(),
                e.id(),
                e.eventHash(),
                e.attemptId(),
                e.delegationId(),
                e.authorizationId(),
                e.authorizationVersion(),
                e.agentId(),
                e.action(),
                input.get("tool"),
                new Parameters(UUID.fromString(input.get("planId")), input.get("merchantId"), input.get("productId")),
                input.get("requestDigest"),
                deadline - 2000,
                deadline,
                new Fixture(scenario, probe, e.eventType() == Evidence.Kind.RETRY));
    }

    static Ticket verified(Envelope envelope, PlatformKeys platform, Evidence start, int version) {
        byte[] raw = envelope.bytes();
        if (!platform.verifyTicket(envelope.keyId(), raw, envelope.signature()))
            throw new IllegalArgumentException("Unverified ticket");
        var t = Envelope.JSON.readValue(raw, Ticket.class);
        if (!t.equals(from(version, start, t.expiresAt, t.fixture.scenario, t.fixture.probe))
                || !ToolScope.digest(start.action(), start.input()).equals(t.requestDigest)
                || !start.agentId().equals("SearchAgent-" + t.parameters.merchantId))
            throw new IllegalArgumentException("Ticket mismatch");
        return t;
    }
}
