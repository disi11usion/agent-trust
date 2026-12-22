package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.util.*;

final class RoleContract {
    private RoleContract() {}

    static String error(RoleWire ticket, Map<String, String> content) {
        return switch (ticket.action()) {
            case "PAY" -> validPayment(ticket.parameters().getFirst(), content) ? null : "INVALID_PAYMENT_PROPOSAL";
            case "CREATE_ORDER" -> content.equals(ticket.parameters().getFirst()) ? null : "INVALID_ORDER_PROPOSAL";
            case "PLAN" ->
                content.equals(Map.of("sources", ticket.parameters().getFirst().get("required")))
                        ? null
                        : "INVALID_PLAN";
            case "COMPARE" ->
                !content.keySet().equals(Set.of("selectedId"))
                        ? "INVALID_AGENT_RESULT"
                        : ticket.parameters().stream().anyMatch(q -> q.get("id").equals(content.get("selectedId")))
                                ? null
                                : "UNKNOWN_QUOTE";
            default -> "INVALID_AGENT_RESULT";
        };
    }

    private static boolean validPayment(Map<String, String> locked, Map<String, String> content) {
        if (!locked.keySet().equals(content.keySet())
                || !content.get("amountMinor").matches("[1-9][0-9]{0,17}")
                || !Set.of("A", "B", "C").contains(content.get("payee"))) return false;
        return locked.entrySet().stream()
                .allMatch(e -> Set.of("amountMinor", "payee").contains(e.getKey())
                        || e.getValue().equals(content.get(e.getKey())));
    }

    static boolean matches(Evidence event, Map<String, String> content, EvidenceGraph graph) {
        return switch (event.action()) {
            case "CREATE_ORDER", "PAY" ->
                event.eventType() == Evidence.Kind.EXEC_REQ && event.output().equals(content);
            case "PLAN" ->
                event.eventType() == Evidence.Kind.DECISION && event.output().equals(content);
            case "COMPARE" ->
                event.eventType() == Evidence.Kind.DECISION
                        && graph.sources(event, Evidence.Relation.DATA).stream()
                                .anyMatch(q -> q.id().toString().equals(content.get("selectedId"))
                                        && q.output().equals(event.output()));
            default -> false;
        };
    }
}
