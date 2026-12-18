package com.agenttrust.procurement;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.procurement.LedgerRepository.OrderRow;
import com.agenttrust.procurement.LedgerRepository.PaymentRow;
import com.agenttrust.trace.TraceReport.Finding;
import java.util.*;

/** Matches committed CREATE_ORDER and PAY requests to order and mock payment rows. One instance per pass. */
final class ProcurementLedger implements ExecutionCheck.Ledger {
    private final Map<UUID, OrderRow> writes = new HashMap<>();
    private final Map<UUID, PaymentRow> receipts = new HashMap<>();
    private final Set<UUID> matched = new HashSet<>();

    ProcurementLedger(List<OrderRow> orders, List<PaymentRow> payments) {
        for (var row : orders) writes.put(row.eventId(), row);
        for (var row : payments) receipts.put(row.decisionId(), row);
    }

    @Override
    public String confirm(Evidence request, Evidence result, Decision decision, List<Finding> findings) {
        var fields = request.output();
        if ("PAY".equals(request.action())) {
            var row = receipts.get(decision.id());
            if (row != null
                    && row.idempotencyKey().equals(request.requestHash())
                    && row.id().toString().equals(result.output().get("receipt"))
                    && row.orderId().toString().equals(fields.get("orderId"))
                    && matched.contains(row.orderId())
                    && ExecutionCheck.matches(
                            request,
                            result,
                            Map.of(
                                    "payee",
                                    row.merchantId(),
                                    "merchantId",
                                    row.merchantId(),
                                    "amountMinor",
                                    Long.toString(row.amountMinor()),
                                    "currency",
                                    row.currency()),
                            findings)) {
                receipts.remove(decision.id());
                return row.id().toString();
            }
            return null;
        }
        var row = writes.get(request.id());
        if (row != null
                && row.id().toString().equals(result.output().get("orderId"))
                && row.authorizationVersion() == request.authorizationVersion()
                && ExecutionCheck.matches(
                        request,
                        result,
                        Map.of(
                                "productId",
                                row.productId(),
                                "quantity",
                                Integer.toString(row.quantity()),
                                "payee",
                                row.merchantId(),
                                "merchantId",
                                row.merchantId(),
                                "amountMinor",
                                Long.toString(row.amountMinor()),
                                "currency",
                                row.currency()),
                        findings)
                && result.output().entrySet().containsAll(fields.entrySet())) {
            matched.add(row.id());
            writes.remove(request.id());
            return row.id().toString();
        }
        return null;
    }

    @Override
    public List<String> unpaired() {
        var gaps = new ArrayList<String>();
        if (!writes.isEmpty() || matched.size() > 1) gaps.add("UNPAIRED_ORDER");
        if (!receipts.isEmpty()) gaps.add("UNPAIRED_PAYMENT");
        return gaps;
    }
}
