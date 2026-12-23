package com.agenttrust;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class NeutralPlatformTest {
    @Test
    void noDomainVocabulary() throws Exception {
        var banned = Pattern.compile(
                "(?i:procurement|scheduling-v1|SearchAgent|Merchant|Calendar|ComparisonAgent|PaymentAgent|PlannerAgent|BookingAgent|SchedulerAgent|OrderAgent)|CREATE_ORDER|BOOK_MEETING|EXEC_(BOOK|ORDER|PAY)|\\b(PAY|SEARCH|COMPARE|LOOKUP|SCHEDULE)\\b");
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (var path : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                var m = banned.matcher(Files.readString(path));
                if (m.find()) fail(path + " uses " + m.group());
            }
        }
    }
}
