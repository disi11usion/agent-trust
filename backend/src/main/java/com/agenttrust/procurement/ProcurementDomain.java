package com.agenttrust.procurement;

import com.agenttrust.authorization.Grant;
import com.agenttrust.authorization.Intent;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceProfile;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Executor;
import com.agenttrust.trace.TraceReport.Finding;
import com.agenttrust.trace.TraceReport.Lineage;
import java.util.*;
import org.springframework.stereotype.Component;

/** Compare merchant quotes, then create one order and pay for it within the confirmed budget. */
@Component
public class ProcurementDomain implements ActionDomain {
    /** Signed into every procurement checkpoint. Changing it would invalidate all existing signatures. */
    public static final String ID = "procurement-v1";

    public static final String EXTERNAL_RULES = "procurement-rules-6";

    @Override
    public String reviewRules(Evidence root) {
        return root != null && root.schemaVersion() == Evidence.EXTERNAL ? EXTERNAL_RULES : rulesVersion();
    }

    static final List<String> REQUEST_FIELDS =
            List.of("productId", "merchantId", "amountMinor", "currency", "quantity", "payee");

    private final EvidenceProfile profile = new EvidenceProfile(
            ID,
            Set.of("PLAN"),
            Set.of("CREATE_ORDER"),
            this::roleAction,
            new com.agenttrust.evidence.ToolScope(
                    "SEARCH", "catalog_search", "SearchAgent-", "merchantId", "required", Set.of("productId")));

    private final LedgerRepository ledger;
    private final ProcurementExecutor executor;

    public ProcurementDomain(LedgerRepository ledger) {
        this.ledger = ledger;
        this.executor = new ProcurementExecutor(ledger);
    }

    @Override
    public String rulesVersion() {
        return "procurement-rules-5";
    }

    @Override
    public EvidenceProfile evidenceProfile() {
        return profile;
    }

    @Override
    public boolean decisionEndsCall(String action) {
        return "PLAN".equals(action);
    }

    @Override
    public Intent intent(String request) {
        return PurchaseIntent.parse(request).toIntent();
    }

    // Only an order proposed under a "reasonable price" request can be approved into a replacement budget.
    @Override
    public Optional<Intent> approvedIntent(String request, Evidence candidate) {
        var original = PurchaseIntent.parse(request);
        if (original.type() != PurchaseIntent.Type.UNRESOLVED || !"CREATE_ORDER".equals(candidate.action()))
            return Optional.empty();
        return Optional.of(original.approved(candidate).toIntent());
    }

    // Field for field what the V1-V3 snapshot signed, so earlier AUTHORIZE events still compare equal.
    @Override
    public Map<String, String> authorizationScope(String request, Intent intent, Grant grant, Evidence candidate) {
        var values = grant.baseSnapshot();
        values.put("currency", grant.limits().get("currency"));
        values.put("quantity", grant.limits().get("maxQuantity"));
        values.put("required", PurchaseIntent.parse(request).required());
        values.put("productId", "KB-1");
        values.put("selection", "LOWEST_TOTAL");
        if (grant.limits().containsKey("maxBudgetMinor"))
            values.put("maximumBudget", grant.limits().get("maxBudgetMinor"));
        if (!PurchaseIntent.Type.PURCHASE_PRODUCT.name().equals(intent.type())) values.put("intentType", intent.type());
        if (candidate != null) values.put("approvedRequestHash", candidate.requestHash());
        return values;
    }

    @Override
    public Intent recordedIntent(Evidence authorization) {
        var values = authorization.output();
        var limits = new HashMap<>(Map.of(
                "productCategory",
                "MECHANICAL_KEYBOARD",
                "currency",
                values.get("currency"),
                "maxQuantity",
                values.get("quantity")));
        if (values.containsKey("maximumBudget")) limits.put("maxBudgetMinor", values.get("maximumBudget"));
        return new Intent(
                values.getOrDefault("intentType", "PURCHASE_PRODUCT"),
                List.of(values.get("actions").split(",")),
                limits);
    }

    @Override
    public Set<String> sideEffectActions() {
        return Set.of("CREATE_ORDER", "PAY");
    }

    @Override
    public String roleAction(String agentId) {
        return switch (agentId) {
            case "PlannerAgent" -> "PLAN";
            case "SearchAgent-A", "SearchAgent-B", "SearchAgent-C" -> "SEARCH";
            case "ComparisonAgent" -> "COMPARE";
            case "OrderAgent" -> "CREATE_ORDER";
            case "PaymentAgent" -> "PAY";
            default -> "";
        };
    }

    @Override
    public List<String> requestFields() {
        return REQUEST_FIELDS;
    }

    @Override
    public void checkEvidence(
            EvidenceGraph graph, Evidence authorization, List<String> missing, List<Finding> findings) {
        ProcurementEvidenceChecks.check(graph, authorization, missing, findings);
    }

    @Override
    public List<Lineage> lineage(EvidenceGraph graph, Evidence authorization, Evidence request) {
        return ProcurementLineage.recover(graph, authorization, request);
    }

    @Override
    public List<Finding> checkRequest(Evidence request, Map<String, String> scope) {
        var findings = new ArrayList<Finding>();
        var fields = request.output();
        for (var field : List.of("productId", "currency", "quantity")) {
            if (!scope.get(field).equals(fields.get(field))) {
                findings.add(new Finding("MISMATCH_" + field, request.id(), scope.get(field), fields.get(field)));
            }
        }
        if (!Objects.equals(fields.get("payee"), fields.get("merchantId"))) {
            findings.add(
                    new Finding("PAYEE_CHANGED", request.id(), fields.get("merchantId"), fields.get("payee"), "payee"));
        }
        long amount;
        try {
            amount = Long.parseLong(fields.get("amountMinor"));
        } catch (NumberFormatException invalid) {
            findings.add(
                    new Finding("INVALID_AMOUNT", request.id(), "BIGINT", fields.get("amountMinor"), "amountMinor"));
            return findings;
        }
        if (amount <= 0
                || (scope.containsKey("maximumBudget") && amount > Long.parseLong(scope.get("maximumBudget")))) {
            findings.add(new Finding(
                    "BUDGET", request.id(), scope.get("maximumBudget"), Long.toString(amount), "amountMinor"));
        }
        return findings;
    }

    // "Reasonable price" requests carry no budget, so the chosen order needs the user's explicit approval.
    @Override
    public Optional<String> approvalReason(Map<String, String> scope, Evidence request) {
        boolean unresolved = "UNRESOLVED".equals(scope.get("intentType")) && "CREATE_ORDER".equals(request.action());
        return unresolved ? Optional.of("PURCHASE_CONFIRMATION_REQUIRED") : Optional.empty();
    }

    @Override
    public Executor executor() {
        return executor;
    }

    @Override
    public ExecutionCheck.Ledger ledger(UUID taskId) {
        return new ProcurementLedger(ledger.orders(taskId), ledger.payments(taskId));
    }
}
