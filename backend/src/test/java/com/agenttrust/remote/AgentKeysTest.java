package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import java.security.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentKeysTest {
    private static void pin(Path directory, String role, PublicKey key) throws Exception {
        Path folder = Files.createDirectories(directory.resolve(role));
        Files.write(folder.resolve(Canonical.sha256(key.getEncoded()) + ".pub"), key.getEncoded());
    }

    @Test
    void rolesAndPlatformHaveSeparateKeys(@TempDir Path work) throws Exception {
        var factory = KeyPairGenerator.getInstance("Ed25519");
        var pair = factory.generateKeyPair();
        Files.write(work.resolve("platform.pub"), pair.getPublic().getEncoded());
        var platform = new PlatformKeys(work.toString(), true);
        var pins = work.resolve("pins");
        assertThatThrownBy(() -> new AgentKeys(platform, "remote", pins.toString(), 19081))
                .isInstanceOf(InvalidKeyException.class);
        for (var role : AgentKeys.ROLES)
            pin(pins, role, factory.generateKeyPair().getPublic());
        assertThatThrownBy(() -> new AgentKeys(platform, "remote", pins.toString(), 19081))
                .isInstanceOf(InvalidKeyException.class);
        for (var worker : AgentKeys.WORKERS)
            pin(pins, worker, factory.generateKeyPair().getPublic());
        var merchant = factory.generateKeyPair().getPublic();
        pin(pins, AgentKeys.MERCHANT, merchant);
        var old = factory.generateKeyPair().getPublic();
        pin(pins, "SearchAgent-A", old);
        var registry = new AgentKeys(platform, "remote", pins.toString(), 19081);
        var id = Canonical.sha256(old.getEncoded());
        assertThat(registry.get("SearchAgent-A", id)).isEqualTo(old);
        assertThat(registry.get("SearchAgent-B", id)).isNull();
        assertThat(platform.trusts(id)).isFalse();
        assertThat(registry.get(AgentKeys.MERCHANT, Canonical.sha256(merchant.getEncoded())))
                .isEqualTo(merchant);
        var overlap = work.resolve("overlap");
        pin(overlap, AgentKeys.MERCHANT, old);
        pin(overlap, "SearchAgent-A", old);
        assertThatThrownBy(() -> new AgentKeys(platform, "local", overlap.toString(), 19081))
                .isInstanceOf(InvalidKeyException.class);
        pin(pins, "SearchAgent-B", old);
        assertThatThrownBy(() -> new AgentKeys(platform, "remote", pins.toString(), 19081))
                .isInstanceOf(InvalidKeyException.class);
        var shared = work.resolve("shared");
        pin(shared, "SearchAgent-A", pair.getPublic());
        assertThatThrownBy(() -> new AgentKeys(platform, "local", shared.toString(), 19081))
                .isInstanceOf(InvalidKeyException.class);
    }
}
