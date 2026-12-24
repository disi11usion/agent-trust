package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.valid;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.Review.Finding;
import com.agenttrust.remote.CallResults.Inspection;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;

/** Per-report projection. Only a uniquely evidenced, unchanged copy can inherit a source. */
final class FieldProvenance {
    enum Kind {
        CALLER_SUPPLIED,
        SIGNED_WITNESS,
        AGENT_COMPUTED,
        AGENT_GENERATED,
        EXTERNAL_UNTRUSTED,
        UNRESOLVED
    }

    enum Transfer {
        MATCHED,
        DRIFT,
        MISSING
    }

    record Source(Kind kind, String agentId, UUID eventId, String field) {}

    record Resolution(Source provenance, Source expectedProvenance, Transfer transfer, boolean hidden) {}

    private static final Source UNKNOWN = new Source(Kind.UNRESOLVED, null, null, null);

    private record Key(UUID task, Integer version, UUID event, String field) {
        Key(Stored scope, UUID event, String field) {
            this(scope.event().taskId(), scope.event().authorizationVersion(), event, field);
        }
    }

    private final Map<Key, Resolution> resolved = new HashMap<>();

    /** Result events arrive in verified journal order. Self references are acyclic by contract. */
    void index(Stored result, Inspection inspection) {
        var fields = new HashMap<String, Finding>();
        for (var f : inspection.findings()) fields.put(f.field(), f);
        var forwarded = new HashMap<String, String>();
        for (var input : inspection.call().body().get("inputs")) {
            var id = id(input, "event");
            fields(input.get("fields")).forEach((key, value) -> forwarded.put(id + "." + key, value));
        }
        var step = new Step(result, inspection, fields, forwarded);
        for (var f : inspection.findings()) resolve(step, f);
    }

    private record Step(
            Stored result, Inspection inspection, Map<String, Finding> findings, Map<String, String> forwarded) {}

    Resolution get(Stored result, String field) {
        return resolved.get(new Key(result, result.id(), field));
    }

    private Resolution resolve(Step step, Finding f) {
        var s = step.result();
        var key = new Key(s, s.id(), f.field());
        var known = resolved.get(key);
        if (known != null) return known;
        var inspection = step.inspection();
        var field = inspection.action().output().get(f.field());
        boolean hidden = field.sensitive();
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
                var local = resolve(step, step.findings().get(name));
                prior = local.provenance();
                hidden |= local.hidden();
            } else if (valid("uuid", owner)) {
                // Review produced this reference from used, not the list of merely offered inputs.
                var upstream = resolved.get(new Key(s, UUID.fromString(owner), name));
                if (upstream != null) {
                    prior = upstream.provenance();
                    hidden |= upstream.hidden();
                }
                var sent = step.forwarded().get(ref);
                transfer =
                        sent == null ? Transfer.MISSING : sent.equals(f.expected()) ? Transfer.MATCHED : Transfer.DRIFT;
            }
            if (f.state().equals("VERIFIED") && (transfer == null || transfer == Transfer.MATCHED)) value = prior;
            else if (prior.kind() != Kind.UNRESOLVED) expected = prior;
        }
        var resolution = new Resolution(value, expected, transfer, hidden);
        resolved.put(key, resolution);
        return resolution;
    }
}
