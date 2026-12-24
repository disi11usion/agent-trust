package com.agenttrust.persistence;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;

/** Only repository constants identify statements. Values are always bound by JdbcClient. */
final class Sql {
    private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();

    private Sql() {}

    static String load(String name) {
        return CACHE.computeIfAbsent(name, key -> {
            if (!key.matches("[a-z]+/[a-z-]+")) throw new IllegalArgumentException(key);
            // The JDK HTTP listener can inherit a class loader outside the executable Boot jar.
            var resource = new ClassPathResource("sql/" + key + ".sql", Sql.class.getClassLoader());
            try {
                var text = resource.getContentAsString(StandardCharsets.UTF_8).strip();
                if (text.isEmpty()) throw new IllegalStateException("Empty SQL: " + key);
                return text;
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot load SQL: " + key, e);
            }
        });
    }
}
