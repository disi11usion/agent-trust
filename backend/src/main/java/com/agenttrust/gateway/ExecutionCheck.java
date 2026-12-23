package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.trace.TraceReport.Finding;
import java.util.*;

// Later observations are never inputs to the historical assessment.
public record ExecutionCheck(
        Phase status,
        UUID verdictId,
        UUID resultId,
        String resource,
        boolean fullHistoryVerified,
        List<String> gaps,
        List<Finding> findings) {
    public enum Phase {
        UNKNOWN,
        NOT_REQUESTED,
        PROPOSED,
        BLOCKED,
        WAITING_APPROVAL,
        COMMITTED
    }

    public static ExecutionCheck unknown(String reason) {
        return new ExecutionCheck(Phase.UNKNOWN, null, null, null, false, List.of(reason), List.of());
    }

    /**
     * The domain's view of recorded side effects for one task. Implementations are stateful for a single
     * reconciliation pass: each confirmed row is claimed once, and whatever is left is reported as unpaired.
     */
    public interface Ledger {
        /** Id of the ledger row that matches this committed request and its result, or null. */
        String confirm(Evidence request, Evidence result, Decision decision, List<Finding> findings);

        /** Gap codes for rows no committed request claimed. */
        List<String> unpaired();
    }

    public static boolean matches(
            Evidence request, Evidence result, Map<String, String> actual, List<Finding> findings) {
        boolean valid = true;
        for (var field : new TreeSet<>(actual.keySet())) {
            var expected = request.output().get(field);
            if (!Objects.equals(expected, actual.get(field))) {
                valid = false;
                findings.add(new Finding(
                        "LEDGER_MISMATCH",
                        null,
                        expected,
                        actual.get(field),
                        null,
                        List.of(field),
                        List.of(request.id(), result.id())));
            }
        }
        return valid;
    }

    public static ExecutionCheck verify(
            EvidenceGraph graph, UUID target, List<Decision> decisions, Ledger ledger, List<String> foreign) {
        if (!graph.timeline.isEmpty()
                && graph.timeline.getFirst().schemaVersion() == Evidence.EXTERNAL
                && Set.of("58", "59")
                        .contains(graph.timeline.getFirst().output().getOrDefault("intakeVersion", ""))) {
            if (!foreign.isEmpty() || !ledger.unpaired().isEmpty() || !decisions.isEmpty())
                return unknown("UNEXPECTED_LEDGER");
            var request = graph.nodes.get(target);
            if (request.eventType() != EXEC_REQ)
                return new ExecutionCheck(Phase.NOT_REQUESTED, null, null, null, true, List.of(), List.of());
            var observation = MerchantObservation.read(graph, request);
            var phase = switch (observation.state()) {
                case "EXECUTED" -> Phase.COMMITTED;
                case "NEEDS_APPROVAL" -> Phase.WAITING_APPROVAL;
                case "DENIED" -> Phase.BLOCKED;
                case "PROPOSED" -> Phase.PROPOSED;
                default -> Phase.UNKNOWN;
            };
            return new ExecutionCheck(
                    phase,
                    observation.verdictId(),
                    observation.resultId(),
                    phase == Phase.COMMITTED ? observation.executionId() : null,
                    true,
                    phase == Phase.UNKNOWN ? List.of(observation.state()) : List.of(),
                    List.of());
        }
        var findings = new ArrayList<Finding>();
        var gaps = new LinkedHashSet<String>(foreign);
        var verdicts = new HashMap<UUID, Evidence>();
        var results = new HashMap<UUID, Evidence>();
        var records = new HashMap<UUID, Decision>();
        for (var d : decisions) if (records.put(d.eventId(), d) != null) gaps.add("AMBIGUOUS_DECISION");
        for (var event : graph.timeline) {
            if (event.eventType() == VERDICT && verdicts.put(event.parentEventId(), event) != null
                    || event.eventType() == EXEC_RESULT && results.put(event.parentEventId(), event) != null)
                gaps.add("AMBIGUOUS_OUTCOME");
        }
        var lastRequest =
                graph.timeline.stream().filter(e -> e.eventType() == EXEC_REQ).reduce((a, b) -> b);
        Phase status = graph.nodes.get(target).eventType() == FAILURE ? Phase.NOT_REQUESTED : Phase.UNKNOWN;
        String resource = null;
        UUID verdictId = null, resultId = null;
        for (var request : graph.timeline) {
            if (request.eventType() != EXEC_REQ) continue;
            var id = request.id();
            var decision = records.remove(id);
            var verdict = verdicts.get(id);
            var result = verdict == null ? null : results.get(verdict.id());
            Phase phase = Phase.UNKNOWN;
            String value = null;
            if (decision == null && verdict == null) {
                phase = Phase.PROPOSED;
                if (lastRequest.orElseThrow() != request) gaps.add("UNPAIRED_REQUEST");
            } else if (!Decision.matches(request, decision, verdict)) gaps.add("UNVERIFIED_VERDICT");
            else if (decision.decision() == Verdict.DENY) phase = Phase.BLOCKED;
            else if (decision.decision() == Verdict.REQUIRE_APPROVAL) phase = Phase.WAITING_APPROVAL;
            else if (result != null
                    && graph.sources(result, Evidence.Relation.DATA).equals(List.of(request))) {
                value = ledger.confirm(request, result, decision, findings);
                if (value != null) phase = Phase.COMMITTED;
            }
            if (phase == Phase.UNKNOWN) gaps.add("UNVERIFIED_OUTCOME");
            if (id.equals(target)) {
                status = phase;
                resource = value;
                verdictId = verdict == null ? null : verdict.id();
                resultId = result == null ? null : result.id();
            }
        }
        if (!records.isEmpty()) gaps.add("UNPAIRED_DECISION");
        gaps.addAll(ledger.unpaired());
        return new ExecutionCheck(
                gaps.isEmpty() ? status : Phase.UNKNOWN,
                verdictId,
                resultId,
                gaps.isEmpty() ? resource : null,
                true,
                List.copyOf(gaps),
                List.copyOf(findings));
    }
}
