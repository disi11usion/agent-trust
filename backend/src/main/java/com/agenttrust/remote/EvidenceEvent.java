package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

record EvidenceEvent(
        UUID id,
        UUID taskId,
        long eventNo,
        UUID parentEventId,
        UUID attemptId,
        Integer authorizationVersion,
        String agentId,
        String eventType,
        String action,
        String sourceType,
        JsonNode input,
        JsonNode output,
        long at) {
    record Stored(
            EvidenceEvent event,
            String eventHash,
            String historyHash,
            byte[] raw,
            byte[] response,
            JsonNode body,
            JsonNode reply) {
        UUID id() {
            return event.id;
        }

        String type() {
            return event.eventType;
        }

        String action() {
            return event.action;
        }

        String agent() {
            return event.agentId;
        }

        UUID attempt() {
            return event.attemptId;
        }

        JsonNode meta() {
            return event.input;
        }

        Map<String, String> content() {
            if (type().equals("EXEC_RESULT")) {
                var map = fields(body.get("parameters"));
                map.put("executionId", str(body, "executionId"));
                return map;
            }
            return fields(body.get("content"));
        }

        Review.Source source() {
            return new Review.Source(id().toString(), action(), content());
        }

        boolean version(int v) {
            return Objects.equals(event.authorizationVersion, v);
        }
    }

    String hash() {
        return digest(obj(kv("profile", PROFILE), kv("event", this)));
    }

    static String head(String prior, String event, byte[] response) {
        return Wire.hash(prior + event + sha256(response));
    }
}
