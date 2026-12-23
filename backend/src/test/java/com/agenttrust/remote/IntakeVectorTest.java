package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;
import static com.agenttrust.remote.IntakeProtocol.*;
import static org.assertj.core.api.Assertions.*;

import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.junit.jupiter.api.Test;

class IntakeVectorTest {
    @Test
    void sharedRawBytes() throws Exception {
        var data = JSON.readTree(Files.readAllBytes(Path.of("../mock-agents/protocol/intake.json")));
        var key = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(
                        Base64.getDecoder().decode(data.get("publicKey").asString())));
        Map<String, Class<?>> types = Map.of(
                "mandate",
                Mandate.class,
                "call-intent",
                Intent.class,
                "call-ticket",
                CallTicket.class,
                "agent-result",
                Result.class,
                "call-ack",
                Ack.class,
                "result-receipt",
                Receipt.class,
                "run-end",
                RunEnd.class);
        types.forEach((kind, type) -> {
            var env = JSON.treeToValue(data.get(kind), Envelope.class);
            assertThatThrownBy(() -> env.open("ticket", key)).isInstanceOf(IllegalArgumentException.class);
            assertThat(JSON.readValue(env.open(kind, key), type)).isNotNull();
        });
    }
}
