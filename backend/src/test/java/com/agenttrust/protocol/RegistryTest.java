package com.agenttrust.protocol;

import static org.junit.jupiter.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import java.security.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegistryTest {
    private static void pin(Path directory, String agent, PublicKey key) throws Exception {
        Files.createDirectories(directory.resolve(agent).resolve("contracts"));
        var folder = Files.createDirectories(directory.resolve(agent).resolve("keys"));
        Files.write(folder.resolve(Canonical.sha256(key.getEncoded()) + ".pub"), key.getEncoded());
    }

    @Test
    void agentsAndPlatformHaveSeparateKeys(@TempDir Path work) throws Exception {
        var factory = KeyPairGenerator.getInstance("Ed25519");
        var own = factory.generateKeyPair().getPublic();
        Files.write(work.resolve("platform.pub"), own.getEncoded());
        var platform = new PlatformKeys(work.toString(), true);
        var pins = work.resolve("pins");
        var old = factory.generateKeyPair().getPublic();
        pin(pins, "Alpha", old);
        pin(pins, "Alpha", factory.generateKeyPair().getPublic());
        var id = Canonical.sha256(old.getEncoded());
        assertEquals(
                "Alpha", new Registry(platform, pins.toString()).pins.get(id).agent());
        assertFalse(platform.trusts(id));
        var agents = new Registry(platform, pins.toString());
        for (var key : java.util.List.of(old, own)) {
            var clients = work.resolve(UUID.randomUUID().toString());
            var dir = Files.createDirectories(clients.resolve("BusinessApp/keys"));
            Files.write(dir.resolve(Canonical.sha256(key.getEncoded()) + ".pub"), key.getEncoded());
            assertThrows(IllegalArgumentException.class, () -> new ClientKeys(platform, agents, clients.toString()));
        }
        pin(pins, "Beta", old);
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, pins.toString()));
        var shared = work.resolve("shared");
        pin(shared, "Alpha", own);
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, shared.toString()));
    }

    @Test
    void contractsAreNeitherLinkedNorRenamed(@TempDir Path pins) throws Exception {
        var platform = new PlatformKeys("ephemeral-test", false);
        var folder = Files.createDirectories(pins.resolve("PlannerAgent/contracts"));
        Files.createDirectories(pins.resolve("PlannerAgent/keys"));
        var source = Path.of("../mock-agents/contracts/PlannerAgent.json").toAbsolutePath();
        var file = folder.resolve(Canonical.sha256(Files.readAllBytes(source)) + ".json");
        Files.copy(source, file);
        assertEquals(1, new Registry(platform, pins.toString()).approved.size());
        var renamed = Files.move(file, folder.resolve("other.json"));
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, pins.toString()));
        Files.delete(renamed);
        Files.createSymbolicLink(file, source);
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, pins.toString()));
    }
}
