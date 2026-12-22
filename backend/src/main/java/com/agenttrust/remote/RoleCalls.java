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

    /** Only the issuing transaction can create a dispatch. A takeover creates a lookup-only job. */
    public static final class Job {
        private final AgentTraceContext context;
        private final byte[] ticket;
        private final java.util.concurrent.atomic.AtomicBoolean consumed =
                new java.util.concurrent.atomic.AtomicBoolean();

        private Job(AgentTraceContext context, byte[] ticket) {
            this.context = context;
            this.ticket = ticket;
        }
    }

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
        var deadline = dispatches.publish(start.taskId(), owner, List.of(start), 2000);
        return sign(start, values, deadline.toInstant().toEpochMilli());
    }

    public List<Job> calendars(UUID owner, List<Evidence> starts) {
        var deadline = dispatches.publish(starts.getFirst().taskId(), owner, starts, 2000);
        return starts.stream()
                .map(e -> sign(
                        e,
                        List.of(Map.of("attendee", e.input().get("attendee"))),
                        deadline.toInstant().toEpochMilli()))
                .toList();
    }

    private Job sign(Evidence start, List<Map<String, String>> values, long deadline) {
        require(enabled()
                && (start.eventType() == Evidence.Kind.ACCEPT
                        || start.eventType() == Evidence.Kind.RETRY && "LOOKUP".equals(start.action()))
                && RoleWire.digest(values).equals(start.input().get("roleDigest")));
        byte[] ticket = Envelope.issue(RoleWire.from(start, values, deadline), proofs.platform());
        proofs.store().issue(start.taskId(), start.attemptId(), ticket);
        return new Job(AgentTraceContext.from(start), ticket);
    }

    public Job lookup(Evidence start) {
        require(enabled());
        return new Job(AgentTraceContext.from(start), null);
    }

    public Reply send(Job job) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        require(job.consumed.compareAndSet(false, true));
        var ctx = job.context;
        return new Reply(ctx, http.request(ctx.agentId(), ctx.attemptId(), job.ticket));
    }

    public List<Result> results(List<Evidence> starts, List<Reply> replies) {
        require(starts.size() == replies.size());
        var rows = proofs.store().load(starts.getFirst().taskId());
        var results = new ArrayList<Result>();
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            results.add(receive(start, replies.get(i), rows.get(start.attemptId())));
        }
        return results;
    }

    public Result receive(Evidence start, Reply reply) {
        return receive(start, reply, proofs.store().load(start.taskId()).get(start.attemptId()));
    }

    private Result receive(Evidence start, Reply reply, ExchangeRepository.Row row) {
        reply.context().requireMatch(start);
        require(row != null && row.response() == null);
        if (reply.raw() != null) proofs.store().receive(start.taskId(), start.attemptId(), reply.raw());
        var result = RoleWire.check(start, row, reply.raw(), proofs.platform(), proofs.keys());
        return new Result(result.error(), result.content(), result.proof());
    }

    public void discard(Reply reply) {
        dispatches.discard(reply.context(), Canonical.sha256(reply.raw() == null ? new byte[0] : reply.raw()));
    }
}
