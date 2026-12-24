package com.agenttrust.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.io.UncheckedIOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;

class SqlTest {
    @Test
    void statementsAreNamedCachedAndIndependentOfTheListenerContextLoader() throws Exception {
        var root = Path.of("src/main/resources/sql");
        var thread = Thread.currentThread();
        var prior = thread.getContextClassLoader();
        try (var files = Files.walk(root)) {
            thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var name = root.relativize(file).toString().replace('\\', '/').replace(".sql", "");
                var text = Sql.load(name);
                assertEquals(Files.readString(file).strip(), text);
                assertSame(text, Sql.load(name));
                assertFalse(text.contains("?"), name);
            }
            assertThrows(IllegalArgumentException.class, () -> Sql.load("../db/migration"));
            assertThrows(UncheckedIOException.class, () -> Sql.load("task/absent"));
        } finally {
            thread.setContextClassLoader(prior);
        }
    }
}
