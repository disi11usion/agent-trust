package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;
import static com.agenttrust.remote.SettlementWire.*;
import static org.assertj.core.api.Assertions.*;

import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.junit.jupiter.api.Test;

class SettlementVectorTest {
    @Test
    void verifyOriginalBytesAndRejectAllOtherDomains() throws Exception {
        var data = JSON.readTree(Files.readAllBytes(Path.of("../mock-agents/protocol/settlement.json")));
        var key = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(
                        Base64.getDecoder().decode(data.get("publicKey").asString())));
        Map<String, Class<?>> types = Map.of(
                "conclusion-request",
                Query.class,
                "conclusion",
                Conclusion.class,
                "execution-receipt",
                Execution.class,
                "execution-ack",
                Acknowledgement.class);
        types.forEach((kind, type) -> {
            var env = JSON.treeToValue(data.get(kind), Envelope.class);
            for (var other : types.keySet())
                if (!other.equals(kind))
                    assertThatThrownBy(() -> env.open(other, key)).isInstanceOf(IllegalArgumentException.class);
            assertThat(JSON.readValue(env.open(kind, key), type)).isNotNull();
        });
    }
}
