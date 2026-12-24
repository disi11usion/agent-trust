package com.agenttrust.remote;

import static com.agenttrust.remote.FieldProvenance.Kind.*;
import static com.agenttrust.remote.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.contract.Contract.*;
import com.agenttrust.contract.Review;
import com.agenttrust.remote.CallResults.Inspection;
import com.agenttrust.remote.EvidenceEvent.Stored;
import com.agenttrust.remote.FieldProvenance.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FieldProvenanceTest {
    private final TaskHistory h = new TaskHistory(null, UUID.randomUUID(), "owner");
    private final FieldProvenance index = new FieldProvenance();
    private int version = 1;

    Stored event(String type, String actor, JsonNode body) {
        var e = new EvidenceEvent(
                UUID.randomUUID(),
                h.task,
                h.all.size() + 1,
                null,
                UUID.randomUUID(),
                version,
                actor,
                type,
                "REPORT",
                "SIGNED",
                obj(),
                obj(),
                1);
        var stored = new Stored(e, "", "", null, null, body, null);
        h.add(stored);
        return stored;
    }

    Stored result(
            String origin, String from, String actual, List<Stored> used, Stored selected, Map<Stored, String> sent) {
        var inputs = sent.entrySet().stream()
                .map(entry -> obj(kv("event", entry.getKey().id()), kv("fields", Map.of("alias", entry.getValue()))))
                .toList();
        var call = event("ACCEPT", "Caller", obj(kv("inputs", inputs), kv("parameters", Map.of("original", "same"))));
        var output = Map.of(
                "alias", new Field("text", origin, from.isEmpty() ? List.of() : List.of(from), false, false, false));
        String witness = origin.equals("witnessed") ? "Tool" : null;
        var action = new Action("REPORT", "query", output, null, null, 1000, 0, witness, null);
        String choice = selected == null ? null : selected.id().toString();
        var content = Map.of("alias", actual);
        var s = event("RETURN", "Worker", obj(kv("content", content), kv("selected", choice)));
        var findings = Review.check(
                action,
                Map.of("original", "same"),
                used.stream().map(Stored::source).toList(),
                choice,
                content,
                Map.of("original", "same"));
        var inspection = new Inspection(call, action, findings, witness);
        h.inspections.put(s.id(), inspection);
        index.index(s, inspection);
        return s;
    }

    Stored copy(Stored source, String sent, String actual) {
        return result("copied", "REPORT.alias", actual, List.of(source), null, Map.of(source, sent));
    }

    Resolution field(Stored s) {
        return index.get(s, "alias");
    }

    @Test
    void selectedEqualValuesInheritOnlyTheChosenWitness() {
        var root = result("witnessed", "Tool.original", "same", List.of(), null, Map.of());
        var relay = copy(root, "same", "same");
        var candidate = result("copied", "input.original", "same", List.of(), null, Map.of());
        var offered = result("external", "", "same", List.of(), null, Map.of());
        var chosen = result(
                "selected",
                "REPORT.alias",
                "same",
                List.of(candidate, relay),
                relay,
                Map.of(candidate, "same", relay, "same", offered, "same"));
        assertThat(field(chosen).provenance()).isEqualTo(new Source(SIGNED_WITNESS, "Tool", root.id(), "original"));
        var call = h.inspections.get(candidate.id()).call();
        assertThat(field(candidate).provenance())
                .isEqualTo(new Source(CALLER_SUPPLIED, "Caller", call.id(), "original"));
    }

    @Test
    void changedValueCannotRegainItsExpectedWitness() {
        var root = result("witnessed", "Tool.original", "same", List.of(), null, Map.of());
        var changed = copy(root, "same", "changed");
        assertThat(field(changed).expectedProvenance()).isEqualTo(field(root).provenance());
        assertThat(field(changed).provenance().kind()).isEqualTo(UNRESOLVED);
        assertThat(field(copy(changed, "changed", "changed")).provenance().kind())
                .isEqualTo(UNRESOLVED);
    }

    @Test
    void restoredValueStillHasAChangedTransfer() {
        var root = result("witnessed", "Tool.original", "same", List.of(), null, Map.of());
        var restored = copy(root, "changed", "same");
        assertThat(h.inspections.get(restored.id()).findings().getFirst().state())
                .isEqualTo("VERIFIED");
        assertThat(field(restored).transfer()).isEqualTo(Transfer.DRIFT);
        assertThat(field(restored).provenance().kind()).isEqualTo(UNRESOLVED);
        assertThat(field(restored).expectedProvenance()).isEqualTo(field(root).provenance());
        assertThat(field(copy(restored, "same", "same")).provenance().kind()).isEqualTo(UNRESOLVED);
    }

    @Test
    void externalRemainsExternalAndMissingOrAmbiguousReferencesAreUnresolved() {
        var external = result("external", "", "same", List.of(), null, Map.of());
        var generated = result("generated", "", "same", List.of(), null, Map.of());
        assertThat(field(copy(external, "same", "same")).provenance().kind()).isEqualTo(EXTERNAL_UNTRUSTED);
        var ambiguous = result(
                "copied",
                "REPORT.alias",
                "same",
                List.of(external, generated),
                null,
                Map.of(external, "same", generated, "same"));
        assertThat(field(ambiguous).provenance().kind()).isEqualTo(UNRESOLVED);
        var absent = result("copied", "REPORT.alias", "same", List.of(generated), null, Map.of());
        assertThat(field(absent).transfer()).isEqualTo(Transfer.MISSING);
        assertThat(field(absent).provenance().kind()).isEqualTo(UNRESOLVED);
        version++;
        assertThat(field(copy(generated, "same", "same")).provenance().kind()).isEqualTo(UNRESOLVED);
    }
}
