package com.agenttrust.trace;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.ledger.HistoryFixture;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

/** Test the joins after envelope verification, independently of the outer journal checks. */
class AuthorizationHistoryTest {
    final TaskHistory h = HistoryFixture.create();
    final UUID grantId = UUID.randomUUID(), mandateId = UUID.randomUUID(), declarationPermit = UUID.randomUUID();
    final String text = "Original", digest = hash(text);
    final byte[] raw = {1, 2, 3};
    final ObjectNode permit = obj(
            kv("taskId", h.task()),
            kv("purpose", "RUN"),
            kv("mandateId", mandateId),
            kv("authorizationVersion", 1),
            kv("authorizationId", grantId),
            kv("requestDigest", digest),
            kv("declarationDigest", sha256(raw)),
            kv("expiresAt", 200));
    final Stored root = event(
            "ROOT",
            null,
            UUID.randomUUID(),
            null,
            obj(
                    kv("originalRequest", text),
                    kv("requestDigest", digest),
                    kv("entryAgent", "Entry"),
                    kv("entryContract", "approved")),
            null,
            obj(
                    kv("taskId", h.task()),
                    kv("purpose", "DECLARE"),
                    kv("mandateId", declarationPermit),
                    kv("audience", "Entry"),
                    kv("requestDigest", digest),
                    kv("target", obj(kv("version", 1)))));
    final Stored declaration = event(
            "DECLARE",
            root.id(),
            declarationPermit,
            null,
            obj(),
            obj(
                    kv("version", 1),
                    kv("requestDigest", digest),
                    kv("mandateId", declarationPermit),
                    kv("plan", List.of("Worker"))),
            null);
    final Stored grant = event(
            "AUTHORIZE",
            declaration.id(),
            grantId,
            1,
            obj(
                    kv("authorizationId", grantId),
                    kv("catalogDigest", "frozen"),
                    kv("declarationDigest", sha256(raw)),
                    kv("expiresAt", 1000)),
            null,
            permit);

    AuthorizationHistoryTest() {
        HistoryFixture.catalog(h, 1, Map.of("Entry", "approved"));
    }

    private Stored event(
            String type,
            UUID parent,
            UUID attempt,
            Integer version,
            ObjectNode meta,
            ObjectNode body,
            ObjectNode reply) {
        var e = new EvidenceEvent(
                UUID.randomUUID(),
                h.task(),
                h.all().size() + 1,
                parent,
                attempt,
                version,
                "Entry",
                type,
                type,
                "SIGNED",
                meta,
                obj(),
                100);
        var s = new Stored(e, "", "", raw, null, body, reply);
        HistoryFixture.add(h, s);
        return s;
    }

    @Test
    void expiryIsAnObservationAndDoesNotRewriteTheGrant() {
        var history = new AuthorizationHistory(h);
        var before = history.snapshot(900).getFirst();
        assertThat(num(permit, "expiresAt")).isLessThan(900);
        assertThat(before.get("expired").asBoolean()).isFalse();
        var expired = history.snapshot(1000).getFirst();
        assertThat(expired.get("expired").asBoolean()).isTrue();
        assertThat(expired.get("revocationEventId").isNull()).isTrue();
        assertThat(expired.put("expired", false)).isEqualTo(before);
        assertThat(id(history.context(grant.id()), "userRequestEventId")).isEqualTo(root.id());
        assertThat(h.all()).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "taskId",
                "authorizationId",
                "authorizationVersion",
                "declarationDigest",
                "requestDigest",
                "entryContract"
            })
    void foreignOrUnboundGrantCannotBePresented(String field) {
        if (field.equals("entryContract")) HistoryFixture.catalog(h, 1, Map.of("Entry", "another"));
        else if (field.equals("authorizationVersion")) permit.put(field, 2);
        else permit.put(field, UUID.randomUUID().toString());
        assertThatThrownBy(() -> new AuthorizationHistory(h))
                .isInstanceOf(Registry.Denied.class)
                .hasMessage("UNTRUSTED_EVIDENCE");
    }
}
