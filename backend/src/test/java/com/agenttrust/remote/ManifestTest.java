package com.agenttrust.remote;

import static org.junit.jupiter.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestTest {
    @Test
    void noLinksOrRenamedContracts(@TempDir Path dir) throws Exception {
        var platform = new PlatformKeys("ephemeral-test", false);
        var folder = Files.createDirectories(dir.resolve("PlannerAgent/contracts"));
        Files.createDirectories(dir.resolve("PlannerAgent/keys"));
        var bad = folder.resolve("other.json");
        var src = Path.of("../mock-agents/contracts/PlannerAgent.json").toAbsolutePath();
        Files.copy(src, bad);
        assertThrows(Exception.class, () -> new Registry(platform, dir.toString()));
        Files.delete(bad);
        Files.createSymbolicLink(folder.resolve(Canonical.sha256(Files.readAllBytes(src)) + ".json"), src);
        assertThrows(Exception.class, () -> new Registry(platform, dir.toString()));
    }
}
