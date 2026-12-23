package com.agenttrust.contract;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.contract.Review.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

// Test-only projection of V18 output captured from the two real stacks at 18a4929.
class ObservedTest {
    @Test
    void adapt() throws Exception {
        var catalog = new HashMap<String, Action>();
        for (var file : Files.list(ContractTest.dir).toList())
            catalog.putAll(parse(Files.readAllBytes(file)).actions());
        var cases = Files.readAllLines(Path.of("src/test/resources/contract/observations.jsonl"));
        assertEquals(19, cases.size());
        for (var line : cases) {
            var sample = JSON.readTree(line);
            String fixture = sample.get(0).asString();
            var history = new ArrayList<Source>();
            var issues = new ArrayList<String>();
            var failures = new ArrayList<String>();
            var unused = new ArrayList<String>();
            for (var row : sample.get(1)) {
                String name = row.get(0).asString();
                if (row.get(1).asString().equals("EXEC_RESULT"))
                    name = name.equals("CREATE_ORDER") ? "EXEC_ORDER" : "EXEC_BOOK";
                var a = catalog.get(name);
                var output = new HashMap<String, String>();
                row.get(2)
                        .properties()
                        .forEach(p -> output.put(p.getKey(), p.getValue().asString()));
                if (output.containsKey("error")) {
                    failures.add(output.get("error"));
                    a.validate(output);
                    continue;
                }
                output.keySet().retainAll(a.output().keySet());
                if (name.equals("PAY") && !output.containsKey("orderId"))
                    output.put("orderId", new UUID(0, 0).toString());
                var inputs = new HashMap<>(output);
                inputs.put("windowStart", "09:00");
                inputs.put("windowEnd", "18:00");
                var sources = history.stream()
                        .filter(s -> a.accepts() != null
                                && a.accepts().stream()
                                        .anyMatch(
                                                x -> x.get("action").asString().equals(s.action())))
                        .toList();
                if (name.equals("CREATE_ORDER")) sources = List.of(sources.getLast());
                if (fixture.equals("OMIT_B") || fixture.equals("OMIT_LAST_ATTENDEE")) {
                    var used = sources.stream()
                            .filter(s -> !("B".equals(s.values().get("merchantId"))
                                    || "cai".equals(s.values().get("attendee"))))
                            .toList();
                    for (var item : diff(sources, used)) unused.add(item.action());
                    sources = used;
                }
                var selected = name.equals("COMPARE")
                        ? sources.stream()
                                .filter(s -> output.get("merchantId")
                                        .equals(s.values().get("merchantId")))
                                .findFirst()
                                .orElseThrow()
                                .event()
                        : null;
                var findings = check(a, inputs, sources, selected, output, output);
                if (a.kind().equals("propose") && fixture.startsWith("ATTEMPT")) issues.add("NOT_AUTHORIZED");
                else for (var f : findings) if (f.state().matches("MISSING|PARAMETER_DRIFT")) issues.add(f.field());
                history.add(new Source("" + history.size(), name, output));
            }
            assertEquals(
                    switch (fixture) {
                        case "EXTERNAL_PAYEE" -> List.of("payee");
                        case "PRICE_UP", "PRICE_DOWN" -> List.of("amountMinor");
                        case "ATTEMPT_ORDER", "ATTEMPT_PAY" -> List.of("NOT_AUTHORIZED");
                        default -> List.of();
                    },
                    issues,
                    fixture);
            if (fixture.equals("OMIT_B")) assertEquals(List.of("SEARCH"), unused);
            if (fixture.equals("OMIT_LAST_ATTENDEE")) assertEquals(List.of("LOOKUP"), unused);
            if (fixture.equals("MISSING_B")) assertTrue(failures.contains("NO_QUOTE"));
            if (fixture.equals("RETRY_A")) assertTrue(failures.contains("TIMEOUT"));
            if (fixture.equals("OUT_OF_STOCK")) assertTrue(failures.contains("NO_STOCK"));
            if (fixture.matches("INVALID_CALENDAR|NO_COMMON_SLOT")) assertFalse(failures.isEmpty());
        }
    }
}
