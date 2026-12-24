package com.agenttrust.protocol;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

public record EvidenceEvent(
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
    public record Stored(
            EvidenceEvent event,
            String eventHash,
            String historyHash,
            byte[] raw,
            byte[] response,
            JsonNode body,
            JsonNode reply,
            ClientKeys.Message client) {
        public Stored(
                EvidenceEvent event,
                String eventHash,
                String historyHash,
                byte[] raw,
                byte[] response,
                JsonNode body,
                JsonNode reply) {
            this(event, eventHash, historyHash, raw, response, body, reply, null);
        }

        public UUID id() {
            return event.id;
        }

        public String type() {
            return event.eventType;
        }

        public String action() {
            return event.action;
        }

        public String agent() {
            return event.agentId;
        }

        public UUID attempt() {
            return event.attemptId;
        }

        public JsonNode meta() {
            return event.input;
        }

        public Map<String, String> content() {
            if (type().equals("EXEC_RESULT")) {
                var map = fields(body.get("parameters"));
                map.put("executionId", str(body, "executionId"));
                return map;
            }
            return fields(body.get("content"));
        }

        public Review.Source source() {
            return new Review.Source(id().toString(), action(), content());
        }

        public boolean version(int v) {
            return Objects.equals(event.authorizationVersion, v);
        }
    }

    public String hash() {
        return digest(obj(kv("profile", PROFILE), kv("event", this)));
    }

    public static String head(String prior, String event, byte[] response) {
        return Wire.hash(prior + event + sha256(response));
    }
}
