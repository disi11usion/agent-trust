package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;
import static org.assertj.core.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;

abstract class ExternalSupport extends IntakeSupport {
    private final String token = UUID.randomUUID().toString().replace("-", "").repeat(2);

    JsonNode api(String path, Object body, int expected) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            var req = HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + web + (path.startsWith("/events/") ? "/api" : "/api/tasks") + path))
                    .header("Content-Type", "application/json")
                    .header("Cookie", "agent_trust_owner=" + token);
            if (body != null) req.POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
            var r = http.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(r.statusCode()).as("%s %s", path, new String(r.body())).isEqualTo(expected);
            return r.body().length == 0 ? null : JSON.readTree(r.body());
        }
    }

    String submit() throws Exception {
        return "/"
                + api("", Map.of("originalRequest", "比较三家商户，购买最低价的同款机械键盘，预算500元"), 200)
                        .get("task")
                        .get("id")
                        .asString();
    }

    PurchaseDriver peer(JsonNode response) throws Exception {
        String raw = response.get("mandate").asString();
        var m = PurchaseDriver.verify(Base64.getDecoder().decode(raw), "mandate");
        return new PurchaseDriver(
                UUID.fromString(m.get("taskId").asString()),
                UUID.fromString(m.get("authorizationId").asString()),
                m.get("expiresAt").asLong()) {
            @Override
            byte[] end() throws Exception {
                return wire(
                        ORCH,
                        "run-end",
                        Map.of(
                                "taskId",
                                task,
                                "authorizationId",
                                grant,
                                "mandateId",
                                m.get("mandateId").asString(),
                                "status",
                                "COMPLETED",
                                "reason",
                                ""));
            }

            @Override
            Map<String, Object> intent(String agent, String action, List<UUID> refs, List<Map<String, String>> args) {
                var i = super.intent(agent, action, refs, args);
                i.put("mandate", raw);
                return i;
            }
        };
    }
}
