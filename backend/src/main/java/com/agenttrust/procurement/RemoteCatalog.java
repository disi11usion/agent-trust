package com.agenttrust.procurement;

import com.agenttrust.procurement.ProcurementAgents.*;
import com.agenttrust.remote.AgentTransport;
import com.agenttrust.runtime.QueryTool;
import java.util.*;

/** This adapter sees only opaque signed tickets, never a signing key or a JDBC handle. */
final class RemoteCatalog implements QueryTool<Query, Quote> {
    private final AgentTransport http;
    private final Map<UUID, byte[]> tickets;

    RemoteCatalog(AgentTransport http, Map<UUID, byte[]> tickets) {
        this.http = http;
        this.tickets = tickets;
    }

    public Quote invoke(Query query) {
        var ctx = query.context();
        var ticket = Objects.requireNonNull(tickets.get(ctx.attemptId()));
        return request(http, query, ticket);
    }

    static Quote lookup(AgentTransport http, Query query) {
        return request(http, query, null);
    }

    private static Quote request(AgentTransport http, Query query, byte[] ticket) {
        var ctx = query.context();
        var raw = http.request(ctx.agentId(), ctx.attemptId(), ticket);
        return new Quote(
                query, 0, false, raw == null ? null : Base64.getEncoder().encodeToString(raw));
    }
}
