package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import java.security.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentKeysTest {
    private static void pin(Path directory, String role, PublicKey key) throws Exception {
        Files.createDirectories(directory.resolve(role).resolve("contracts"));
        Path folder = Files.createDirectories(directory.resolve(role).resolve("keys"));
        Files.write(folder.resolve(Canonical.sha256(key.getEncoded()) + ".pub"), key.getEncoded());
    }

    @Test
    void rolesAndPlatformHaveSeparateKeys(@TempDir Path work) throws Exception {
        var factory = KeyPairGenerator.getInstance("Ed25519");
        var pair = factory.generateKeyPair();
        Files.write(work.resolve("platform.pub"), pair.getPublic().getEncoded());
        var platform = new PlatformKeys(work.toString(), true);
        var pins = work.resolve("pins");
        var old = factory.generateKeyPair().getPublic();
        pin(pins, "Alpha", old);
        pin(pins, "Alpha", factory.generateKeyPair().getPublic());
        var registry = new Registry(platform, pins.toString());
        var id = Canonical.sha256(old.getEncoded());
        assertThat(registry.pins.get(id).agent()).isEqualTo("Alpha");
        assertThat(platform.trusts(id)).isFalse();
        pin(pins, "Beta", old);
        assertThatThrownBy(() -> new Registry(platform, pins.toString())).isInstanceOf(IllegalArgumentException.class);
        var shared = work.resolve("shared");
        pin(shared, "Alpha", pair.getPublic());
        assertThatThrownBy(() -> new Registry(platform, shared.toString()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
