package com.agenttrust;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ArchitectureTest {
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i:procurement|scheduling-v1|SearchAgent|Merchant|Calendar|ComparisonAgent|PaymentAgent|PlannerAgent|BookingAgent|SchedulerAgent|OrderAgent)|CREATE_ORDER|BOOK_MEETING|EXEC_(BOOK|ORDER|PAY)|\\b(PAY|SEARCH|COMPARE|LOOKUP|SCHEDULE)\\b");
    private static final Pattern OUTBOUND =
            Pattern.compile("java\\.net\\.http\\.|RestClient|WebClient|HttpURLConnection|new Socket\\(");

    /** The platform knows no scenario, and its only outbound call reads an executor's own records. */
    @Test
    void platformStaysNeutralAndPassive() throws Exception {
        int clients = 0;
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (var path : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                var source = Files.readString(path);
                var word = DOMAIN.matcher(source);
                assertFalse(word.find(), () -> path + " uses " + word.group());
                if (!OUTBOUND.matcher(source).find()) continue;
                assertTrue(path.endsWith("ExecutorClient.java"), path::toString);
                assertTrue(source.contains(".GET()"));
                assertFalse(source.matches("(?s).*\\.(POST|PUT|DELETE|method)\\(.*"));
                clients++;
            }
        }
        assertEquals(1, clients);
    }
}
