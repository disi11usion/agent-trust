package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.JSON;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import org.junit.jupiter.api.Test;

class ProtocolTest {
    @Test
    void canonicalRequest() throws Exception {
        var sample = JSON.readTree(Files.readAllBytes(Path.of("../mock-agents/protocol/request.json")));
        assertEquals(sample.get("digest").asString(), Wire.requestDigest(sample));
    }

    @Test
    void precedence() {
        assertEquals(
                "NOT_AUTHORIZED",
                Evaluation.reason(false, false, false, false, false, true, true, true, true, true, true, true));
        assertEquals(
                "UNTRUSTED_EVIDENCE",
                Evaluation.reason(true, true, true, true, true, true, true, true, true, true, true, true));
    }

    @Test
    void vectors() throws Exception {
        var cases = JSON.readTree(Files.readAllBytes(Path.of("../mock-agents/protocol/v60.json")));
        assertEquals(15, cases.size());
        for (var item : cases.properties()) {
            var key = java.security.KeyFactory.getInstance("Ed25519")
                    .generatePublic(new java.security.spec.X509EncodedKeySpec(
                            Wire.decode(item.getValue().get("spki").asString())));
            var env = Envelope.JSON.treeToValue(item.getValue().get("envelope"), Envelope.class);
            assertTrue(JSON.readTree(env.open(item.getKey(), key)).isObject());
            assertThrows(IllegalArgumentException.class, () -> env.open("wrong", key));
        }
    }
}
