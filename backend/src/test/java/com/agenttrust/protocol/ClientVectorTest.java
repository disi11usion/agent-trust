package com.agenttrust.protocol;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Canonical;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import org.junit.jupiter.api.Test;

class ClientVectorTest {
    @Test
    void verifyBusinessEnvelope() throws Exception {
        var json = Envelope.JSON.readTree(Files.readAllBytes(Path.of("../apps/shared/vector.json")));
        assertThat(Canonical.hash("owner", "a".repeat(64)))
                .isEqualTo(json.get("subject").asString());
        var key = KeyFactory.getInstance("Ed25519")
                .generatePublic(
                        new X509EncodedKeySpec(Wire.decode(json.get("publicKey").asString())));
        var signed = Envelope.JSON.treeToValue(json.get("envelope"), Envelope.class);
        assertThat(signed.open(json.get("kind").asString(), key))
                .isEqualTo(json.get("text").asString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
