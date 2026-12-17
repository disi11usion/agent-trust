package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

// Later observations are never inputs to the historical assessment.
public record ExecutionCheck(
        Phase status, UUID verdictId, UUID resultId, String resource, boolean fullHistoryVerified, List<String> gaps) {
    public enum Phase {
        UNKNOWN,
        PROPOSED,
        BLOCKED,
        WAITING_APPROVAL,
        COMMITTED
    }

    public static ExecutionCheck unknown(String reason) {
        return new ExecutionCheck(Phase.UNKNOWN, null, null, null, false, List.of(reason));
    }

    /**
     * The domain's view of recorded side effects for one task. Implementations are stateful for a single
     * reconciliation pass: each confirmed row is claimed once, and whatever is left is reported as unpaired.
     */
    public interface Ledger {
        /** Id of the ledger row that matches this committed request and its result, or null. */
        String confirm(Evidence request, Evidence result, Decision decision);

        /** Gap codes for rows no committed request claimed. */
        List<String> unpaired();
    }

    public static ExecutionCheck verify(EvidenceGraph graph, UUID target, List<Decision> decisions, Ledger ledger) {
        var gaps = new LinkedHashSet<String>();
        var verdicts = new HashMap<UUID, Evidence>();
        var results = new HashMap<UUID, Evidence>();
        var records = new HashMap<UUID, Decision>();
        for (var d : decisions) if (records.put(d.eventId(), d) != null) gaps.add("AMBIGUOUS_DECISION");
        for (var event : graph.timeline) {
            if (event.eventType() == VERDICT && verdicts.put(event.parentEventId(), event) != null
                    || event.eventType() == EXEC_RESULT && results.put(event.parentEventId(), event) != null)
                gaps.add("AMBIGUOUS_OUTCOME");
        }
        Phase status = Phase.UNKNOWN;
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
            if (decision == null && verdict == null) phase = Phase.PROPOSED;
            else if (!Decision.matches(request, decision, verdict)) gaps.add("UNVERIFIED_VERDICT");
            else if (decision.decision() == Verdict.DENY) phase = Phase.BLOCKED;
            else if (decision.decision() == Verdict.REQUIRE_APPROVAL) phase = Phase.WAITING_APPROVAL;
            else if (result != null
                    && graph.sources(result, Evidence.Relation.DATA).equals(List.of(request))) {
                value = ledger.confirm(request, result, decision);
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
                List.copyOf(gaps));
    }
}
