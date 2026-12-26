package com.agenttrust.ledger;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.ledger.SettlementWire.Execution;
import com.agenttrust.protocol.Envelope;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry.Denied;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

/** Exercise the binding layer directly, independently of outer signature and journal validation. */
class ExecutionBindingsTest {
    final UUID task = UUID.randomUUID(),
            attempt = UUID.randomUUID(),
            request = UUID.randomUUID(),
            auth = UUID.randomUUID(),
            nonce = UUID.randomUUID(),
            callId = UUID.randomUUID();
    final byte[] envelope = {4, 5, 6}, ticket = {1, 2, 3};
    final ObjectNode parameters = obj(kv("copies", "2"));
    final ObjectNode intent = obj(
            kv("taskId", task),
            kv("attemptId", attempt),
            kv("action", "STAMP"),
            kv("callee", "Press"),
            kv("parameters", obj()),
            kv("inputs", List.of(obj(kv("event", request), kv("fields", parameters)))));
    final ObjectNode query = obj(
            kv("taskId", task),
            kv("attemptId", attempt),
            kv("requestId", request),
            kv("ticketDigest", sha256(ticket)),
            kv("requestDigest", requestDigest(intent)),
            kv("nonce", nonce));
    final ObjectNode grant = obj(kv("authorizationId", auth));
    final ObjectNode credential = obj(
            kv("eventId", callId),
            kv("taskId", task),
            kv("attemptId", attempt),
            kv("callee", "Press"),
            kv("authorizationId", auth),
            kv("authorizationVersion", 1),
            kv("action", "STAMP"),
            kv("upstream", List.of(request)),
            kv("requestDigest", requestDigest(intent)),
            kv("issuedAt", 1),
            kv("expiresAt", 9000));
    final ObjectNode conclusion = query.deepCopy()
            .put("conclusionId", UUID.randomUUID().toString())
            .put("authorizationId", auth.toString())
            .put("authorizationVersion", 1)
            .put("action", "STAMP")
            .put("value", "TRUSTED")
            .put("reasonCode", "VERIFIED")
            .put("historyHash", "prefix")
            .put("issuedAt", 100)
            .put("expiresAt", 200);
    final ObjectNode receipt = obj(
            kv("taskId", task),
            kv("attemptId", attempt),
            kv("requestId", request),
            kv("ticketDigest", sha256(ticket)),
            kv("requestDigest", requestDigest(intent)),
            kv("authorizationId", auth),
            kv("authorizationVersion", 1),
            kv("action", "STAMP"),
            kv("parameters", parameters),
            kv("executionId", UUID.randomUUID()),
            kv("executedAt", 100),
            kv("conclusionDigest", sha256(envelope)));
    final ExecutionBindings index = new ExecutionBindings();

    Stored stored(UUID id, String type, long number, ObjectNode body, ObjectNode reply, byte[] response) {
        var event = new EvidenceEvent(
                id,
                task,
                number,
                request,
                attempt,
                1,
                "Press",
                type,
                "STAMP",
                "SIGNED",
                obj(kv("messageKey", nonce)),
                obj(kv("value", str(conclusion, "value")), kv("reasonCode", str(conclusion, "reasonCode"))),
                100);
        return new Stored(event, "event", "head", null, response, body, reply);
    }

    final Stored call = stored(callId, "ACCEPT", 3, intent, credential, ticket);
    final Stored proposal = stored(request, "EXEC_REQ", 2, obj(kv("content", parameters)), null, null);
    final Stored verdict = stored(UUID.randomUUID(), "VERDICT", 4, query, conclusion, envelope);

    @Test
    void unknownRulesAreDistinctFromDamagedSnapshots() {
        var policy = obj(kv("policyVersion", "future"), kv("engineVersion", VerdictReplay.ENGINE));
        var context = obj(kv("policy", policy), kv("policyDigest", digest(policy)));
        assertThat(VerdictReplay.support(context)).isEqualTo("POLICY_UNAVAILABLE");
        ((ObjectNode) context.get("policy")).put("engineVersion", "future");
        context.put("policyDigest", digest(context.get("policy")));
        assertThat(VerdictReplay.support(context)).isEqualTo("ENGINE_UNSUPPORTED");
        ((ObjectNode) verdict.meta()).set("decision", context.put("policyDigest", "damaged"));
        assertThatThrownBy(this::register).isInstanceOf(IllegalArgumentException.class);
    }

    void register() {
        index.register(verdict, call, proposal, auth, "prefix");
    }

    void resolve(long number) {
        index.resolve(call, proposal, "Press", Envelope.JSON.treeToValue(receipt, Execution.class), number);
    }

    @Test
    void requiresUniquePriorEnvelopeAndTrustedValue() {
        assertThatThrownBy(() -> resolve(5)).isInstanceOf(Denied.class);
        register();
        resolve(5);
        assertThatThrownBy(() -> resolve(4)).isInstanceOf(Denied.class);
        assertThatThrownBy(this::register).isInstanceOf(Denied.class);
    }

    // Timing, grant, parameter and digest mismatches use signed receipts in verdict_binding.py.
    @Test
    void receiptRequiresTheRegisteredActor() {
        register();
        var execution = Envelope.JSON.treeToValue(receipt, Execution.class);
        assertThatThrownBy(() -> index.resolve(call, proposal, "Other", execution, 5))
                .isInstanceOf(Denied.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nonce", "historyHash"})
    void rejectsVerdictMismatch(String key) {
        conclusion.put(key, UUID.randomUUID().toString());
        assertThatThrownBy(this::register).isInstanceOf(Denied.class);
    }
}
