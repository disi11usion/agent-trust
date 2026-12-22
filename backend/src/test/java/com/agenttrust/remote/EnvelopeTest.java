package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Canonical;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EnvelopeTest {
    record Vector(String publicKey, String otherKey, Envelope envelope) {}

    PublicKey key(String encoded) throws Exception {
        return KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"48600", "486.00", "true"})
    void signedFieldsCannotChangeJsonType(String value) {
        var payload = """
            {"version":3,"ticketDigest":"digest","attemptId":"00000000-0000-0000-0000-000000000001",
             "agentId":"OrderAgent","content":{"amountMinor":%s},"completedAt":123}
            """.formatted(value);
        assertThatThrownBy(() -> Envelope.JSON.readValue(payload, RoleWire.Response.class))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
    }

    @Test
    void sharedRawBytes() throws Exception {
        var vector = Envelope.JSON.readValue(
                Files.readAllBytes(Path.of("../mock-agents/protocol/vector.json")), Vector.class);
        var env = vector.envelope();
        var publicKey = key(vector.publicKey());
        assertThat(new String(env.open("ticket", publicKey), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("{\"商品\": \"机械键盘\", \"编号\": 42}\n");
        for (String type : List.of("agent-result", "merchant-receipt", "merchant-calls"))
            assertThatThrownBy(() -> env.open(type, publicKey)).isInstanceOf(IllegalArgumentException.class);
        var other = key(vector.otherKey());
        var wrong = new Envelope(env.payload(), Canonical.sha256(other.getEncoded()), env.signature());
        assertThatThrownBy(() -> wrong.open("ticket", other)).isInstanceOf(IllegalArgumentException.class);
        var changed = new Envelope("YWJj", env.keyId(), env.signature());
        assertThatThrownBy(() -> changed.open("ticket", publicKey)).isInstanceOf(IllegalArgumentException.class);
    }
}
