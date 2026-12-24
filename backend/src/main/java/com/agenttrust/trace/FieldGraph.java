package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.require;
import static com.agenttrust.trace.FieldGraph.Position.*;
import static com.agenttrust.trace.FieldGraph.Reason.*;

import com.agenttrust.contract.Review.*;
import com.agenttrust.ledger.FieldProvenance;
import com.agenttrust.ledger.FieldProvenance.Transfer;
import com.agenttrust.ledger.Inspection;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

/** One shared adjacency index per verified task snapshot. Output values live in redacted lineage. */
record FieldGraph(List<Node> nodes, List<Edge> edges, List<Issue> issues) {
    enum Position {
        OUTPUT,
        PARAMETER,
        WITNESS,
        FAILURE
    }

    enum Relation {
        COPIED_FROM,
        SELECTED_FROM,
        COMPUTED_FROM,
        CALL_PARAMETER,
        WITNESSED_BY
    }

    enum Meaning {
        MATCHED,
        DECLARED,
        CANDIDATE,
        EXPECTED
    }

    enum Reason {
        MISSING_RESULT,
        MISSING_FIELD,
        MISSING_PARAMETER,
        MISSING_SELF,
        AMBIGUOUS_COPY,
        MISSING_TRANSFER,
        TRANSFER_DRIFT,
        RESULT_DRIFT
    }

    record Node(
            String id,
            UUID eventId,
            Position position,
            String field,
            String agentId,
            boolean sensitive,
            String value) {}

    record Edge(String source, String target, Relation kind, Meaning meaning, String reference, Transfer transfer) {}

    record Issue(String target, String reference, UUID sourceEventId, Reason reason) {}

    static String key(Stored event, Position position, String field) {
        return event.id() + ":" + position + ":" + field;
    }

    static final class Index {
        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final Set<Edge> edges = new LinkedHashSet<>();
        private final Set<Issue> issues = new LinkedHashSet<>();
        private final TaskHistory h;

        Index(TaskHistory h) {
            this.h = h;
        }

        boolean hiddenParameter(Stored call, String name) {
            var parameter = nodes.get(key(call, PARAMETER, name));
            return parameter != null && parameter.sensitive();
        }

        FieldGraph snapshot() {
            return new FieldGraph(List.copyOf(nodes.values()), List.copyOf(edges), List.copyOf(issues));
        }

        void add(Stored result, Inspection inspection, FieldProvenance origins, Map<String, String> forwarded) {
            // A signed failure has a reserved error field but no ordinary contract findings.
            if (result.type().equals("FAILURE")) {
                var id = key(result, FAILURE, "error");
                nodes.put(
                        id,
                        new Node(
                                id,
                                result.id(),
                                FAILURE,
                                "error",
                                result.agent(),
                                false,
                                result.content().get("error")));
            }
            // Register every sibling before connecting self references, regardless of dictionary order.
            for (var f : inspection.findings()) {
                var id = key(result, OUTPUT, f.field());
                var hidden = origins.get(result, f.field()).hidden();
                nodes.put(id, new Node(id, result.id(), OUTPUT, f.field(), result.agent(), hidden, null));
            }
            for (var f : inspection.findings()) {
                var origin = inspection.action().output().get(f.field()).origin();
                var target = key(result, OUTPUT, f.field());
                boolean ambiguous = origin.equals("copied") && f.sources().size() > 1;
                if (ambiguous)
                    issues.add(new Issue(
                            target,
                            inspection.action().output().get(f.field()).from().getFirst(),
                            null,
                            AMBIGUOUS_COPY));
                for (var ref : f.references()) {
                    if (ref.resolved() == null) {
                        issues.add(new Issue(target, ref.declared(), null, MISSING_RESULT));
                        continue;
                    }
                    connect(result, inspection, f, ref, origin, ambiguous, forwarded);
                }
            }
        }

        private void connect(
                Stored result,
                Inspection inspection,
                Finding f,
                Reference ref,
                String origin,
                boolean ambiguous,
                Map<String, String> forwarded) {
            String target = key(result, OUTPUT, f.field());
            var parts = ref.resolved().split("\\.", 2);
            String name = parts[1];
            var position = origin.equals("witnessed") ? WITNESS : parts[0].equals("input") ? PARAMETER : OUTPUT;
            var event = switch (position) {
                case PARAMETER -> inspection.call();
                case WITNESS, FAILURE -> result;
                case OUTPUT -> parts[0].equals("self") ? result : h.byId().get(UUID.fromString(parts[0]));
            };
            require(event != null
                    && event.event().taskId().equals(result.event().taskId())
                    && event.version(result.event().authorizationVersion()));
            var value = f.sources().get(ref.resolved());
            if (value == null) {
                var reason = position == PARAMETER ? MISSING_PARAMETER : event == result ? MISSING_SELF : MISSING_FIELD;
                issues.add(new Issue(target, ref.declared(), event.id(), reason));
                return;
            }
            String source = key(event, position == OUTPUT && event.type().equals("FAILURE") ? FAILURE : position, name);
            Transfer transfer = null;
            if (position == OUTPUT) {
                require(nodes.containsKey(source));
                if (event != result) {
                    require(event.event().eventNo() < inspection.call().event().eventNo());
                    transfer = FieldProvenance.transfer(forwarded, ref.resolved(), value);
                    if (transfer != Transfer.MATCHED)
                        issues.add(new Issue(
                                target,
                                ref.declared(),
                                event.id(),
                                transfer == Transfer.DRIFT ? TRANSFER_DRIFT : MISSING_TRANSFER));
                }
            } else {
                var agent = position == PARAMETER ? event.agent() : inspection.witnessAgent();
                require(agent != null);
                boolean hidden = nodes.get(target).sensitive()
                        || nodes.containsKey(source) && nodes.get(source).sensitive();
                nodes.put(source, new Node(source, event.id(), position, name, agent, hidden, hidden ? null : value));
            }
            if (f.state().equals("PARAMETER_DRIFT"))
                issues.add(new Issue(target, ref.declared(), event.id(), RESULT_DRIFT));
            var relation = switch (origin) {
                case "computed" -> Relation.COMPUTED_FROM;
                case "selected" -> Relation.SELECTED_FROM;
                case "witnessed" -> Relation.WITNESSED_BY;
                default -> position == PARAMETER ? Relation.CALL_PARAMETER : Relation.COPIED_FROM;
            };
            var meaning = ambiguous
                    ? Meaning.CANDIDATE
                    : origin.equals("computed")
                            ? Meaning.DECLARED
                            : f.state().equals("VERIFIED") && (transfer == null || transfer == Transfer.MATCHED)
                                    ? Meaning.MATCHED
                                    : Meaning.EXPECTED;
            edges.add(new Edge(source, target, relation, meaning, ref.declared(), transfer));
        }
    }
}
