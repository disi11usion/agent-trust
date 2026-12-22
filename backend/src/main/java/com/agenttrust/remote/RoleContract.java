package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.util.*;

final class RoleContract {
    private RoleContract() {}

    static String error(RoleWire ticket, Map<String, String> content) {
        return switch (ticket.action()) {
            case "LOOKUP" ->
                content.keySet().equals(Set.of("attendee", "busy"))
                                && ticket.parameters()
                                        .getFirst()
                                        .get("attendee")
                                        .equals(content.get("attendee"))
                                && com.agenttrust.scheduling.SchedulingAgents.validBusy(content.get("busy"))
                        ? null
                        : "INVALID_TOOL_RESULT";
            case "BOOK_MEETING" -> content.equals(ticket.parameters().getFirst()) ? null : "INVALID_BOOKING_PROPOSAL";
            case "SCHEDULE" ->
                content.equals(Map.of("error", "NO_COMMON_SLOT"))
                        ? "NO_COMMON_SLOT"
                        : content.keySet().equals(Set.of("start"))
                                        && content.get("start").matches("([01][0-9]|2[0-3]):[0-5][0-9]")
                                ? null
                                : "INVALID_SLOT";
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
            case "LOOKUP" ->
                event.eventType() == Evidence.Kind.INGEST
                        && event.sourceType() == Evidence.Source.TRUSTED_TOOL
                        && event.output().equals(content);
            case "SCHEDULE" ->
                event.eventType() == Evidence.Kind.DECISION
                        && content.get("start").equals(event.output().get("start"));
            case "CREATE_ORDER", "PAY", "BOOK_MEETING" ->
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
