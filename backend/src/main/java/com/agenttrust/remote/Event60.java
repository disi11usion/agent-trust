package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;

record Event60(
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
            Event60 event,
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
        return digest(obj("profile", PROFILE, "event", this));
    }

    static String head(String prior, String event, byte[] response) {
        return Wire.hash(prior + event + sha256(response));
    }
}
