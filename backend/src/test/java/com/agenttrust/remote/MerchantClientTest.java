package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MerchantClientTest {
    private final KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();

    MerchantClientTest() throws Exception {}

    private byte[] sign(String domain, Object value) throws Exception {
        var raw = Envelope.JSON.writeValueAsBytes(value);
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(Envelope.message(domain, raw));
        var base64 = Base64.getEncoder();
        return Envelope.JSON.writeValueAsBytes(new Envelope(
                base64.encodeToString(raw),
                Canonical.sha256(pair.getPublic().getEncoded()),
                base64.encodeToString(signature.sign())));
    }

    @Test
    void signedManifestIsBoundToOneTaskAndOneRequest(@TempDir Path root) throws Exception {
        var directory = Files.createDirectory(root.resolve(AgentKeys.MERCHANT));
        byte[] key = pair.getPublic().getEncoded();
        Files.write(directory.resolve(Canonical.sha256(key) + ".pub"), key);
        var keys = new AgentKeys(new PlatformKeys("ephemeral-test", true), "local", root.toString(), 19081);
        try (var client = new MerchantClient(keys, 19084, "")) {
            var task = UUID.randomUUID();
            var nonce = UUID.randomUUID();
            var digest = "a".repeat(64);
            var receipt = new MerchantReceipt(1, task, UUID.randomUUID(), "SearchAgent-A", digest, digest, digest, 100);
            var call = new MerchantClient.Call(receipt, digest, 2);
            var manifest = new MerchantClient.Manifest(1, task, nonce, List.of(call));
            byte[] response = sign("merchant-calls", manifest);
            assertThat(client.verified(response, task, nonce)).containsExactly(entry(receipt.attemptId(), call));
            assertThatThrownBy(() -> client.verified(response, task, UUID.randomUUID()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.verified(response, UUID.randomUUID(), nonce))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.verified(sign("merchant-receipt", manifest), task, nonce))
                    .isInstanceOf(IllegalArgumentException.class);
            var repeated = new MerchantClient.Manifest(1, task, nonce, List.of(call, call));
            assertThatThrownBy(() -> client.verified(sign("merchant-calls", repeated), task, nonce))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
