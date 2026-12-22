package com.agenttrust.remote;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public record RoleCalls(AgentProofs proofs, AgentTransport http, DispatchRepository dispatches) {
    public boolean enabled() {
        return proofs.keys().remote;
    }

    public record Job(AgentTraceContext context, byte[] ticket) {}

    public record Reply(AgentTraceContext context, byte[] raw) {}

    public record Result(String error, Map<String, String> content, Map<String, String> proof) {}

    public static Map<String, String> arguments(
            Map<String, String> args, List<Map<String, String>> values, String fixture) {
        var fields = new HashMap<>(args);
        fields.put("roleDigest", RoleWire.digest(values));
        fields.put("roleFixture", fixture);
        return fields;
    }

    public Job issue(UUID owner, Evidence start, List<Map<String, String>> values) {
        require(enabled()
                && start.eventType() == Evidence.Kind.ACCEPT
                && RoleWire.digest(values).equals(start.input().get("roleDigest")));
        var deadline = dispatches.publish(start.taskId(), owner, List.of(start), 2000);
        byte[] ticket =
                Envelope.issue(RoleWire.from(start, values, deadline.toInstant().toEpochMilli()), proofs.platform());
        proofs.store().issue(start.taskId(), start.attemptId(), ticket);
        return new Job(AgentTraceContext.from(start), ticket);
    }

    public Job lookup(Evidence start) {
        require(enabled());
        return new Job(AgentTraceContext.from(start), null);
    }

    public Reply send(Job job) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        var ctx = job.context();
        return new Reply(ctx, http.request(ctx.agentId(), ctx.attemptId(), job.ticket()));
    }

    public Result receive(Evidence start, Reply reply) {
        reply.context().requireMatch(start);
        var row = proofs.store().load(start.taskId()).get(start.attemptId());
        require(row != null && row.response() == null);
        if (reply.raw() != null) proofs.store().receive(start.taskId(), start.attemptId(), reply.raw());
        var result = RoleWire.check(start, row, reply.raw(), proofs.platform(), proofs.keys());
        return new Result(result.error(), result.content(), result.proof());
    }

    public void discard(Reply reply) {
        dispatches.discard(reply.context(), Canonical.sha256(reply.raw() == null ? new byte[0] : reply.raw()));
    }
}
