package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.util.*;

final class RoleContract {
    private RoleContract() {}

    static String error(RoleWire ticket, Map<String, String> content) {
        return switch (ticket.action()) {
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

    static boolean matches(Evidence event, Map<String, String> content, EvidenceGraph graph) {
        return switch (event.action()) {
            case "CREATE_ORDER" ->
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
