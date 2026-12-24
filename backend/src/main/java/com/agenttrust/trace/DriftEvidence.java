package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.DriftAnalysis.*;
import static com.agenttrust.trace.FieldGraph.*;

import com.agenttrust.contract.Review.Finding;
import com.agenttrust.ledger.FieldProvenance;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

/** Compare authenticated originals, then apply both endpoint disclosure rules to the entire triple. */
final class DriftEvidence {
    private final TaskHistory h;
    private final Map<String, Finding> findings = new HashMap<>();
    private final Map<UUID, Map<String, String>> sent = new HashMap<>();

    DriftEvidence(TaskHistory h) {
        this.h = h;
        h.inspections().forEach((id, inspection) -> {
            for (var f : inspection.findings()) findings.put(key(h.byId().get(id), Position.OUTPUT, f.field()), f);
        });
    }

    private String forwarded(Stored call, Node source) {
        return sent.computeIfAbsent(call.id(), _ -> {
                    var values = new HashMap<String, String>();
                    for (var input : call.body().get("inputs")) {
                        var event = id(input, "event");
                        fields(input.get("fields")).forEach((name, value) -> values.put(event + "." + name, value));
                    }
                    return values;
                })
                .get(source.eventId() + "." + source.field());
    }

    List<Observation> compare(Edge edge, Node source, Node target) {
        var f = findings.get(target.id());
        boolean resultDrift = f.state().equals("PARAMETER_DRIFT") && edge.kind() != Relation.COMPUTED_FROM;
        boolean transferDrift = edge.transfer() == FieldProvenance.Transfer.DRIFT;
        if (!transferDrift && !resultDrift) return List.of();
        var result = h.byId().get(target.eventId());
        var call = h.inspections().get(result.id()).call();
        String original = f.sources().get(reference(source, target, edge));
        String forwarded = edge.transfer() == null ? null : forwarded(call, source);
        var outcome = classify(transferDrift, edge.kind() == Relation.COMPUTED_FROM, original, forwarded, f.actual());
        var observations = new ArrayList<Observation>();
        if (transferDrift)
            observations.add(observation(
                    Stage.TRANSFER, call, source, target, result, original, forwarded, f.actual(), outcome));
        if (resultDrift && outcome != Outcome.REPEATED)
            observations.add(
                    observation(Stage.RESULT, call, source, target, result, original, forwarded, f.actual(), outcome));
        return List.copyOf(observations);
    }

    private static String reference(Node source, Node target, Edge edge) {
        return source.position() == Position.PARAMETER
                        || source.position() == Position.WITNESS
                        || source.eventId().equals(target.eventId())
                ? edge.reference()
                : source.eventId() + "." + source.field();
    }

    static Outcome classify(boolean transferDrift, boolean computed, String original, String sent, String actual) {
        if (computed) return Outcome.COMPUTED;
        if (!transferDrift) return Outcome.CHANGED;
        if (actual.equals(sent)) return Outcome.REPEATED;
        if (actual.equals(original)) return Outcome.RESTORED;
        return Outcome.CHANGED_AGAIN;
    }

    Observation executionTransfer(Stored call, Node source) {
        var original = h.byId().get(source.eventId()).content().get(source.field());
        return observation(
                Stage.TRANSFER,
                call,
                source,
                null,
                null,
                original,
                forwarded(call, source),
                null,
                Outcome.REGISTRATION_ONLY);
    }

    private static Observation observation(
            Stage stage,
            Stored call,
            Node source,
            Node target,
            Stored result,
            String original,
            String forwarded,
            String actual,
            Outcome outcome) {
        boolean hidden = source.sensitive() || target != null && target.sensitive();
        var signer = stage == Stage.TRANSFER ? call : result;
        String key = stage == Stage.TRANSFER ? call.id() + ":" + source.id() : target.id();
        return new Observation(
                stage + ":" + key,
                stage,
                signer.id(),
                signer.agent(),
                call.id(),
                call.attempt(),
                call.agent(),
                str(call.body(), "callee"),
                source.id(),
                source.eventId(),
                source.field(),
                target == null ? null : target.id(),
                result == null ? null : result.id(),
                target == null ? null : target.field(),
                result == null ? null : result.agent(),
                hidden ? null : original,
                hidden ? null : forwarded,
                hidden ? null : actual,
                hidden,
                outcome);
    }
}
