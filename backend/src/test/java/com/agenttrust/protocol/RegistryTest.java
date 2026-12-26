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
    void retirementPrecedesCacheLookupForEveryDomain(@TempDir Path root) throws Exception {
        var platform = new PlatformKeys("ephemeral-test", false);
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        pin(root, "Alpha", pair.getPublic());
        var id = Canonical.sha256(pair.getPublic().getEncoded());
        var active = new Registry(platform, root.toString());
        var retired = Files.createDirectories(root.resolve("Alpha/retired/100"));
        Files.move(root.resolve("Alpha/keys/" + id + ".pub"), retired.resolve(id + ".pub"));
        var history = new Registry(platform, root.toString());
        for (var kind : java.util.List.of(
                "agent-manifest",
                "task-declaration",
                "call-intent",
                "agent-result",
                "call-ack",
                "run-end",
                "tool-receipt",
                "conclusion-request",
                "execution-receipt",
                "executor-calls")) {
            var signer = Signature.getInstance("Ed25519");
            signer.initSign(pair.getPrivate());
            var body = "{\"issuedAt\":1}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            signer.update(Envelope.message(kind, body));
            var raw = Envelope.JSON.writeValueAsBytes(new Envelope(Wire.encode(body), id, Wire.encode(signer.sign())));
            assertEquals("Alpha", active.open(kind, raw).actor());
            assertEquals("Alpha", history.historical(kind, raw, 99).actor());
            assertThrows(Registry.Denied.class, () -> history.historical(kind, raw, 100));
            assertThrows(Registry.Denied.class, () -> history.historical(kind, raw, 101));
            assertThrows(Registry.Denied.class, () -> history.open(kind, raw));
            assertFalse(history.signed(raw));
        }
        pin(root, "Alpha", pair.getPublic());
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, root.toString()));
    }

    @Test
    void multipleRevisionsRequireAnExplicitCurrentDigest(@TempDir Path pins) throws Exception {
        var platform = new PlatformKeys("ephemeral-test", false);
        var dir = pins.resolve("PlannerAgent");
        var folder = Files.createDirectories(dir.resolve("contracts"));
        Files.createDirectory(dir.resolve("keys"));
        var first = Files.readString(Path.of("../mock-agents/contracts/PlannerAgent.json"));
        for (var revision : java.util.List.of(first, first.replace("text", "integer"))) {
            var raw = revision.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(folder.resolve(Canonical.sha256(raw) + ".json"), raw);
        }
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, pins.toString()));
        var marker = Files.writeString(dir.resolve("current"), "0".repeat(64));
        assertThrows(IllegalArgumentException.class, () -> new Registry(platform, pins.toString()));
        var digest = Canonical.sha256(first.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Files.writeString(marker, digest);
        var registry = new Registry(platform, pins.toString());
        assertEquals(java.util.Set.of(digest), registry.approved().keySet());
        var bytes = first.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertSame(registry.approved().get(digest), registry.frozenContract(digest, bytes));
        bytes[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> registry.frozenContract(digest, bytes));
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
