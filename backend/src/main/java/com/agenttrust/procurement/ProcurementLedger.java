package com.agenttrust.procurement;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.procurement.LedgerRepository.OrderRow;
import com.agenttrust.procurement.LedgerRepository.PaymentRow;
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
    public String confirm(Evidence request, Evidence result, Decision decision) {
        var fields = request.output();
        if ("PAY".equals(request.action())) {
            var row = receipts.get(decision.id());
            if (row != null
                    && row.idempotencyKey().equals(request.requestHash())
                    && row.id().toString().equals(result.output().get("receipt"))
                    && row.orderId().toString().equals(fields.get("orderId"))
                    && matched.contains(row.orderId())
                    && matches(fields, row.merchantId(), row.amountMinor(), row.currency())) {
                receipts.remove(decision.id());
                return row.id().toString();
            }
            return null;
        }
        var row = writes.get(request.id());
        if (row != null
                && row.id().toString().equals(result.output().get("orderId"))
                && row.authorizationVersion() == request.authorizationVersion()
                && row.productId().equals(fields.get("productId"))
                && Integer.toString(row.quantity()).equals(fields.get("quantity"))
                && matches(fields, row.merchantId(), row.amountMinor(), row.currency())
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

    private static boolean matches(Map<String, String> fields, String merchant, long amount, String currency) {
        return merchant.equals(fields.get("merchantId"))
                && merchant.equals(fields.get("payee"))
                && Long.toString(amount).equals(fields.get("amountMinor"))
                && currency.equals(fields.get("currency"));
    }
}
