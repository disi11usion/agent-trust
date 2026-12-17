package com.agenttrust.procurement;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.gateway.Executor;
import com.agenttrust.procurement.LedgerRepository.Command;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import java.util.*;

/** Orders are written inline; the payment is proposed afterwards and paid when the user triggers it. */
final class ProcurementExecutor implements Executor {
    private final LedgerRepository ledger;

    ProcurementExecutor(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    @Override
    public Stage stage(String action) {
        return switch (action) {
            case "CREATE_ORDER" -> Stage.INLINE;
            case "PAY" -> Stage.FOLLOW_UP;
            default -> throw new IllegalArgumentException("Not a procurement side effect: " + action);
        };
    }

    @Override
    public String resourceField(String action) {
        return "PAY".equals(action) ? "receipt" : "orderId";
    }

    // The payment must still name the order row exactly as it was locked.
    @Override
    public Optional<String> precondition(Evidence request) {
        if (!"PAY".equals(request.action())) return Optional.empty();
        UUID locked = UUID.fromString(request.output().get("orderId"));
        return ledger.matchesOrder(command(request, request.requestHash()), locked)
                ? Optional.empty()
                : Optional.of("LOCK_MISMATCH");
    }

    @Override
    public Map<String, String> commit(Evidence request, String requestHash, UUID decisionId) {
        var command = command(request, requestHash);
        if ("PAY".equals(request.action())) {
            UUID locked = UUID.fromString(request.output().get("orderId"));
            return Map.of("receipt", ledger.pay(command, locked, decisionId).toString());
        }
        var values = new HashMap<>(request.output());
        values.put("orderId", ledger.order(command).toString());
        return values;
    }

    @Override
    public Optional<Evidence> next(EvidenceRecorder writer, Evidence result, String inputs) {
        if (!"CREATE_ORDER".equals(result.action())) return Optional.empty();
        return Optional.of(new ScenarioRuntime(writer).proposePayment(result, Scenario.valueOf(inputs)));
    }

    private static Command command(Evidence request, String requestHash) {
        var values = request.output();
        return new Command(
                request.taskId(),
                request.id(),
                request.authorizationVersion(),
                values.get("productId"),
                values.get("merchantId"),
                Long.parseLong(values.get("amountMinor")),
                values.get("currency"),
                Integer.parseInt(values.get("quantity")),
                requestHash);
    }
}
