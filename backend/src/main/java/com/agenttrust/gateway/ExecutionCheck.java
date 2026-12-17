package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.LedgerRepository.*;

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

    public static ExecutionCheck verify(
            EvidenceGraph graph,
            UUID target,
            List<Decision> decisions,
            List<OrderRow> orders,
            List<PaymentRow> payments) {
        var gaps = new LinkedHashSet<String>();
        var verdicts = new HashMap<UUID, Evidence>();
        var results = new HashMap<UUID, Evidence>();
        var records = new HashMap<UUID, Decision>();
        var writes = new HashMap<UUID, OrderRow>();
        var receipts = new HashMap<UUID, PaymentRow>();
        for (var d : decisions) if (records.put(d.eventId(), d) != null) gaps.add("AMBIGUOUS_DECISION");
        for (var row : orders) writes.put(row.eventId(), row);
        for (var row : payments) receipts.put(row.decisionId(), row);
        for (var event : graph.timeline) {
            if (event.eventType() == VERDICT && verdicts.put(event.parentEventId(), event) != null
                    || event.eventType() == EXEC_RESULT && results.put(event.parentEventId(), event) != null)
                gaps.add("AMBIGUOUS_OUTCOME");
        }
        var matched = new HashSet<UUID>();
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
                var fields = request.output();
                if ("PAY".equals(request.action())) {
                    var row = receipts.get(decision.id());
                    if (row != null
                            && row.idempotencyKey().equals(request.requestHash())
                            && row.id().toString().equals(result.output().get("receipt"))
                            && row.orderId().toString().equals(fields.get("orderId"))
                            && matched.contains(row.orderId())
                            && matches(fields, row.merchantId(), row.amountMinor(), row.currency())) {
                        value = row.id().toString();
                        receipts.remove(decision.id());
                    }
                } else {
                    var row = writes.get(id);
                    if (row != null
                            && row.id().toString().equals(result.output().get("orderId"))
                            && row.authorizationVersion() == request.authorizationVersion()
                            && row.productId().equals(fields.get("productId"))
                            && Integer.toString(row.quantity()).equals(fields.get("quantity"))
                            && matches(fields, row.merchantId(), row.amountMinor(), row.currency())
                            && result.output().entrySet().containsAll(fields.entrySet())) {
                        value = row.id().toString();
                        matched.add(row.id());
                        writes.remove(id);
                    }
                }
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
        if (!writes.isEmpty() || matched.size() > 1) gaps.add("UNPAIRED_ORDER");
        if (!receipts.isEmpty()) gaps.add("UNPAIRED_PAYMENT");
        return new ExecutionCheck(
                gaps.isEmpty() ? status : Phase.UNKNOWN,
                verdictId,
                resultId,
                gaps.isEmpty() ? resource : null,
                true,
                List.copyOf(gaps));
    }

    private static boolean matches(Map<String, String> fields, String merchant, long amount, String currency) {
        return merchant.equals(fields.get("merchantId"))
                && merchant.equals(fields.get("payee"))
                && Long.toString(amount).equals(fields.get("amountMinor"))
                && currency.equals(fields.get("currency"));
    }
}
