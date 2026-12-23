package com.agenttrust.contract;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ContractTest {
    static Path dir = Path.of("../mock-agents/contracts");

    @Test
    void schemaExamples() throws Exception {
        var schema = com.networknt.schema.JsonSchemaFactory.getInstance(com.networknt.schema.SpecVersion.VersionFlag.V7)
                .getSchema(Files.readString(dir.resolve("../protocol/contract.schema.json")));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var files = Files.list(dir).sorted().toList();
        assertEquals(13, files.size());
        for (var f : files) {
            var raw = Files.readString(f);
            assertTrue(schema.validate(mapper.readTree(raw)).isEmpty());
            var contract = Contract.parse(raw.getBytes());
            assertEquals(contract.agentId() + ".json", f.getFileName().toString());
            for (String bad : List.of(
                    raw.replace("contractVersion", "version"),
                    raw.replace("self", "proxy"),
                    raw.replaceFirst("name", "other"))) {
                assertFalse(schema.validate(mapper.readTree(bad)).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> Contract.parse(bad.getBytes()));
            }
        }
    }

    @Test
    void scalarAndScope() {
        assertFalse(Contract.valid("time", "24:00"));
        assertFalse(Contract.valid("integer", "01"));
        assertFalse(Contract.valid("text", "\n"));
        assertTrue(Contract.valid("integer", "-42"));
        assertEquals(List.of("a"), Review.diff(List.of("a", "b"), List.of("b", "c")));
    }

    @Test
    void bounds() throws Exception {
        var c = Contract.parse(Files.readAllBytes(dir.resolve("OrderAgent.json")));
        var grant = Contract.JSON.readTree("""
 {"actions":["CREATE_ORDER"],"limits":{"CREATE_ORDER.amountMinor":{"max":50000}},"reconfirm":[],"maxExecutions":{}}
 """);
        var s = Scope.read(grant, List.of(c));
        var narrow = Scope.read(Contract.JSON.readTree(grant.toString().replace("50000", "40000")), List.of(c));
        assertTrue(s.expands(narrow));
        assertFalse(narrow.expands(s));
        assertFalse(s.allows(c.actions().get("CREATE_ORDER"), Map.of("amountMinor", "50001")));
        assertTrue(s.allows(c.actions().get("CREATE_ORDER"), Map.of("amountMinor", "50000")));
    }
}
