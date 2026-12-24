package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.valid;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.Review.Finding;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;

/** Per-report projection. Only a uniquely evidenced, unchanged copy can inherit a source. */
public final class FieldProvenance {
    public enum Kind {
        CALLER_SUPPLIED,
        SIGNED_WITNESS,
        SIGNED_FAILURE,
        AGENT_COMPUTED,
        AGENT_GENERATED,
        EXTERNAL_UNTRUSTED,
        UNRESOLVED
    }

    public enum Transfer {
        MATCHED,
        DRIFT,
        MISSING
    }

    public record Source(Kind kind, String agentId, UUID eventId, String field) {}

    public record Resolution(Source provenance, Source expectedProvenance, Transfer transfer, boolean hidden) {}

    private static final Source UNKNOWN = new Source(Kind.UNRESOLVED, null, null, null);

    private record Key(UUID task, Integer version, UUID event, String field) {
        Key(Stored scope, UUID event, String field) {
            this(scope.event().taskId(), scope.event().authorizationVersion(), event, field);
        }
    }

    private final Map<Key, Resolution> resolved = new HashMap<>();
    private final Set<Key> sensitive = new HashSet<>();
    private final Set<Key> visiting = new HashSet<>();

    /** Apply the same disclosure rule before issuing or replaying a confirmation mandate. */
    public static Map<String, String> visibleParameters(TaskHistory h, Stored request) {
        var index = new FieldProvenance();
        for (var s : h.all) {
            var inspection = h.inspections.get(s.id());
            if (inspection != null) index.index(s, inspection);
            if (s == request) break;
        }
        var parameters = request.content();
        parameters.keySet().removeIf(key -> index.get(request, key).hidden());
        return parameters;
    }

    /** Result events arrive in verified journal order. Self references are acyclic by contract. */
    public Map<String, String> index(Stored result, Inspection inspection) {
        if (result.type().equals("FAILURE")) {
            var error = new Source(Kind.SIGNED_FAILURE, result.agent(), result.id(), "error");
            resolved.put(new Key(result, result.id(), "error"), new Resolution(error, null, null, false));
        }
        inspection.action().output().forEach((name, field) -> {
            if (field.sensitive()) sensitive.add(new Key(result, result.id(), name));
        });
        var protectedInputs = new HashSet<String>();
        for (var f : inspection.findings()) {
            var definition = inspection.action().output().get(f.field());
            if (definition.sensitive() && definition.origin().matches("copied|selected|witnessed")) {
                for (var ref : f.sources().keySet()) {
                    if (definition.origin().equals("witnessed") || ref.startsWith("input.")) protectedInputs.add(ref);
                }
            }
        }
        var fields = new HashMap<String, Finding>();
        for (var f : inspection.findings()) fields.put(f.field(), f);
        var forwarded = new HashMap<String, String>();
        for (var input : inspection.call().body().get("inputs")) {
            var id = id(input, "event");
            fields(input.get("fields")).forEach((key, value) -> forwarded.put(id + "." + key, value));
        }
        var step = new Step(result, inspection, fields, forwarded, protectedInputs);
        for (var f : inspection.findings()) resolve(step, f);
        return forwarded;
    }

    private record Step(
            Stored result,
            Inspection inspection,
            Map<String, Finding> findings,
            Map<String, String> forwarded,
            Set<String> protectedInputs) {}

    public Resolution get(Stored result, String field) {
        return resolved.get(new Key(result, result.id(), field));
    }

    public static Transfer transfer(Map<String, String> forwarded, String ref, String expected) {
        var sent = forwarded.get(ref);
        return sent == null ? Transfer.MISSING : sent.equals(expected) ? Transfer.MATCHED : Transfer.DRIFT;
    }

    private Resolution resolve(Step step, Finding f) {
        var s = step.result();
        var key = new Key(s, s.id(), f.field());
        var known = resolved.get(key);
        if (known != null) return known;
        if (!visiting.add(key)) throw new Registry.Denied(422, "UNTRUSTED_EVIDENCE");
        var inspection = step.inspection();
        var field = inspection.action().output().get(f.field());
        // Disclosure follows every explicit copy candidate, independently of source uniqueness.
        boolean hidden = field.sensitive();
        if (field.origin().equals("witnessed")
                && !Collections.disjoint(f.sources().keySet(), step.protectedInputs())) hidden = true;
        if (field.origin().matches("copied|selected")) {
            for (String ref : f.sources().keySet()) {
                hidden |= step.protectedInputs().contains(ref);
                var parts = ref.split("\\.", 2);
                if (parts[0].equals("self") && step.findings().containsKey(parts[1]))
                    resolve(step, step.findings().get(parts[1]));
                if (parts[0].equals("self") || valid("uuid", parts[0])) {
                    var event = parts[0].equals("self") ? s.id() : UUID.fromString(parts[0]);
                    hidden |= sensitive.contains(new Key(s, event, parts[1]));
                }
            }
        }
        var origin = field.origin();
        var value = switch (origin) {
            case "generated" -> new Source(Kind.AGENT_GENERATED, s.agent(), s.id(), f.field());
            case "computed" -> new Source(Kind.AGENT_COMPUTED, s.agent(), s.id(), f.field());
            case "external" -> new Source(Kind.EXTERNAL_UNTRUSTED, s.agent(), s.id(), f.field());
            case "witnessed" ->
                inspection.witnessAgent() != null && f.state().equals("VERIFIED")
                        ? new Source(
                                Kind.SIGNED_WITNESS,
                                inspection.witnessAgent(),
                                s.id(),
                                field.from().getFirst().split("\\.", 2)[1])
                        : UNKNOWN;
            default -> UNKNOWN;
        };
        Source expected = null;
        Transfer transfer = null;
        if ((origin.equals("copied") || origin.equals("selected"))
                && f.sources().size() == 1
                && f.expected() != null) {
            var ref = f.sources().keySet().iterator().next();
            var parts = ref.split("\\.", 2);
            var owner = parts[0];
            var name = parts[1];
            var call = inspection.call();
            Source prior = UNKNOWN;
            if (origin.equals("selected") && !owner.equals(maybe(s.body(), "selected"))) {
                prior = UNKNOWN;
            } else if (owner.equals("input")) {
                prior = new Source(Kind.CALLER_SUPPLIED, call.agent(), call.id(), name);
            } else if (owner.equals("self") && step.findings().containsKey(name)) {
                prior = resolve(step, step.findings().get(name)).provenance();
            } else if (valid("uuid", owner)) {
                // Review produced this reference from used, not the list of merely offered inputs.
                var upstream = resolved.get(new Key(s, UUID.fromString(owner), name));
                if (upstream != null) {
                    prior = upstream.provenance();
                }
                transfer = transfer(step.forwarded(), ref, f.expected());
            }
            if (f.state().equals("VERIFIED") && (transfer == null || transfer == Transfer.MATCHED)) value = prior;
            else if (prior.kind() != Kind.UNRESOLVED) expected = prior;
        }
        var resolution = new Resolution(value, expected, transfer, hidden);
        visiting.remove(key);
        if (hidden) sensitive.add(key);
        resolved.put(key, resolution);
        return resolution;
    }
}
