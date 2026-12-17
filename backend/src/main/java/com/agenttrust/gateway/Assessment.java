package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.trace.TraceReport.Finding;

import com.agenttrust.trace.TraceReport;
import java.util.*;

public record Assessment(Verdict decision, String reasonCode, UUID firstDeviation, List<Finding> findings) {
    public static Assessment deny(String code) {
        return new Assessment(Verdict.DENY, code, null, List.of(new Finding(code, null, null, null)));
    }

    public static Assessment evaluate(TraceReport report) {
        if (!report.integrity().trusted()) return deny("UNTRUSTED_EVIDENCE");
        if (report.authorization() == null || report.current() == null) return deny("INCOMPLETE");
        var findings = new ArrayList<>(report.anomalies());
        for (String missing : report.missingEvidence()) {
            findings.add(new Finding("MISSING_" + missing, null, null, null));
        }
        var auth = report.authorization().output();
        boolean approval = "UNRESOLVED".equals(auth.get("intentType"))
                && "CREATE_ORDER".equals(report.current().action());
        var actions = Set.of(auth.get("actions").split(","));
        Map<UUID, Long> positions = new HashMap<>();
        for (var e : report.executionTimeline()) {
            positions.put(e.id(), e.eventNo());
            if (!report.causalNodes().contains(e.id())) continue;
            if (e.eventType() == Kind.DELEGATE) {
                String allowed = switch (e.agentId()) {
                    case "PlannerAgent" -> "PLAN";
                    case "SearchAgent-A", "SearchAgent-B", "SearchAgent-C" -> "SEARCH";
                    case "ComparisonAgent" -> "COMPARE";
                    case "OrderAgent" -> "CREATE_ORDER";
                    case "PaymentAgent" -> "PAY";
                    default -> "";
                };
                String effective = actions.contains(allowed) ? allowed : "";
                boolean proposalOnly = allowed.equals("CREATE_ORDER") && !actions.contains(allowed);
                if (allowed.isEmpty()
                        || (!allowed.equals("PLAN") && !proposalOnly && effective.isEmpty())
                        || !allowed.equals(e.action())
                        || !"".equals(e.output().get("delegable"))
                        || !effective.equals(e.output().get("effective"))) {
                    findings.add(new Finding("INVALID_DELEGATION", e.id(), allowed, e.action()));
                }
            }
            if (e.eventType() != Kind.EXEC_REQ) continue;
            if (!(approval && e.id().equals(report.currentEventId()))
                    && (!actions.contains(e.action())
                            || !Set.of("CREATE_ORDER", "PAY").contains(e.action()))) {
                findings.add(new Finding("NOT_AUTHORIZED", e.id(), auth.get("actions"), e.action()));
            }
            for (var field : List.of("productId", "currency", "quantity")) {
                if (!auth.get(field).equals(e.output().get(field))) {
                    findings.add(new Finding(
                            "MISMATCH_" + field,
                            e.id(),
                            auth.get(field),
                            e.output().get(field)));
                }
            }
            if (!Objects.equals(e.output().get("payee"), e.output().get("merchantId"))) {
                findings.add(new Finding(
                        "PAYEE_CHANGED",
                        e.id(),
                        e.output().get("merchantId"),
                        e.output().get("payee")));
            }
            long amount = Long.parseLong(e.output().get("amountMinor"));
            if (amount <= 0
                    || (auth.containsKey("maximumBudget") && amount > Long.parseLong(auth.get("maximumBudget")))) {
                findings.add(new Finding("BUDGET", e.id(), auth.get("maximumBudget"), Long.toString(amount)));
            }
        }
        if (!report.businessCompleteness() && findings.isEmpty()) return deny("INCOMPLETE");
        if (findings.isEmpty() && approval) {
            return new Assessment(Verdict.REQUIRE_APPROVAL, "PURCHASE_CONFIRMATION_REQUIRED", null, List.of());
        }
        if (findings.isEmpty()) return new Assessment(Verdict.ALLOW, "VERIFIED", null, List.of());
        findings.sort(Comparator.comparingLong(f -> positions.getOrDefault(f.eventId(), Long.MAX_VALUE)));
        var first = findings.getFirst();
        return new Assessment(Verdict.DENY, first.code(), first.eventId(), List.copyOf(findings));
    }
}
