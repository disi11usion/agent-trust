package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.Evidence.Relation;
import com.agenttrust.procurement.SearchRetry;
import java.util.*;

/** Bind both signed declarations to their graph projections, including unused offers. */
final class IntakeLinks {
    private IntakeLinks() {}

    static void intent(EvidenceGraph graph, Evidence start, Intent intent) {
        var registration = graph.nodes.get(start.parentEventId());
        if (start.eventType() == RETRY) {
            valid(registration.id().equals(intent.retryOf()) && SearchRetry.valid(graph, start, registration));
            var first =
                    SearchRetry.original(graph, registration, start.occurredAt().toEpochMilli());
            registration = graph.nodes.get(first.parentEventId());
        } else valid(start.eventType() == ACCEPT && intent.retryOf() == null);
        valid(registration.eventType() == DELEGATE
                && Envelope.JSON
                        .writeValueAsString(intent.upstream())
                        .equals(start.input().get("provided")));
        equalIds(graph, registration, Relation.DATA, intent.upstream());
    }

    static void result(EvidenceGraph graph, Evidence start, Evidence event, Result result) {
        var used = result.used();
        var offered = Envelope.JSON.readValue(start.input().get("provided"), UUID[].class);
        valid(List.of(offered).containsAll(used));
        var observation = event.eventType() == RETURN ? graph.nodes.get(event.parentEventId()) : event;
        valid(start.id().equals(observation.parentEventId()));
        if (observation.eventType() == DECISION && "COMPARE".equals(start.action())) {
            equalIds(graph, observation, Relation.DECISION, used);
            UUID selected = UUID.fromString(result.content().get("selectedId"));
            valid(used.contains(selected));
            equalIds(graph, observation, Relation.DATA, List.of(selected));
        } else equalIds(graph, observation, Relation.DATA, used);
        if (observation.eventType() == FAILURE || observation.eventType() == EXEC_REQ)
            valid(observation.output().equals(result.content()));
        if (observation.eventType() == INGEST)
            valid(observation.output().entrySet().containsAll(result.content().entrySet()));
    }

    private static void equalIds(EvidenceGraph graph, Evidence event, Relation kind, List<UUID> expected) {
        var ids = graph.sources(event, kind).stream().map(Evidence::id).toList();
        valid(ids.size() == expected.size() && new HashSet<>(ids).equals(new HashSet<>(expected)));
    }
}
