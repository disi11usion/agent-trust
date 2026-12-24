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

    @Test
    void negativeVerdictCannotBackExecution() {
        conclusion.put("value", "DEVIATION").put("reasonCode", "REVOKED");
        ((ObjectNode) verdict.event().output()).put("value", "DEVIATION").put("reasonCode", "REVOKED");
        register();
        assertThatThrownBy(() -> resolve(5)).isInstanceOf(Denied.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "taskId",
                "attemptId",
                "requestId",
                "authorizationId",
                "action",
                "ticketDigest",
                "requestDigest",
                "conclusionDigest",
                "authorizationVersion",
                "before",
                "end",
                "parameters",
                "actor"
            })
    void rejectsReceiptMismatch(String key) {
        register();
        switch (key) {
            case "before" -> receipt.put("executedAt", 99);
            case "end" -> receipt.put("executedAt", 200);
            case "authorizationVersion" -> receipt.put(key, 2);
            case "parameters" -> receipt.set(key, obj());
            case "actor" -> {
                assertThatThrownBy(() -> index.resolve(
                                call, proposal, "Other", Envelope.JSON.treeToValue(receipt, Execution.class), 5))
                        .isInstanceOf(Denied.class);
                return;
            }
            default -> receipt.put(key, UUID.randomUUID().toString());
        }
        assertThatThrownBy(() -> resolve(5)).isInstanceOf(Denied.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "taskId",
                "attemptId",
                "requestId",
                "authorizationId",
                "action",
                "ticketDigest",
                "requestDigest",
                "nonce",
                "historyHash"
            })
    void rejectsVerdictMismatch(String key) {
        conclusion.put(key, UUID.randomUUID().toString());
        assertThatThrownBy(this::register).isInstanceOf(Denied.class);
    }
}
