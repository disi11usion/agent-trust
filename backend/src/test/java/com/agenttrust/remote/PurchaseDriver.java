package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Envelope.JSON;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.security.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** Test-only peer. The platform gets public pins and never signs an agent's message. */
class PurchaseDriver {
    static final String ORCH = "Orchestrator";
    final UUID task, grant;
    final Envelope mandate;
    final List<UUID> quotes = new ArrayList<>();
    final List<Map<String, String>> prices = new ArrayList<>();
    UUID plan, comparison, request, registration;
    static final Map<String, String> ORDER = Map.of(
            "productId",
            "KB-1",
            "merchantId",
            "A",
            "payee",
            "A",
            "quantity",
            "1",
            "currency",
            "CNY",
            "amountMinor",
            "48600");

    PurchaseDriver(UUID task, UUID grant, long expires) throws Exception {
        this.task = task;
        this.grant = grant;
        mandate = sign(
                "Platform",
                "mandate",
                Map.of(
                        "taskId",
                        task,
                        "authorizationId",
                        grant,
                        "authorizationVersion",
                        1,
                        "purpose",
                        "START",
                        "scenario",
                        "STANDARD",
                        "expiresAt",
                        expires,
                        "mandateId",
                        UUID.randomUUID(),
                        "target",
                        ""));
    }

    static Envelope sign(String actor, String kind, Object body) throws Exception {
        byte[] raw = body instanceof byte[] b ? b : JSON.writeValueAsBytes(body);
        var pair = IntakeSupport.pairs.get(actor);
        var sig = Signature.getInstance("Ed25519");
        sig.initSign(pair.getPrivate());
        sig.update(Envelope.message(kind, raw));
        return new Envelope(
                Base64.getEncoder().encodeToString(raw),
                sha256(pair.getPublic().getEncoded()),
                Base64.getEncoder().encodeToString(sig.sign()));
    }

    static byte[] wire(String actor, String kind, Object body) throws Exception {
        return JSON.writeValueAsBytes(sign(actor, kind, body));
    }

    static byte[] send(String route, byte[] raw, int status) throws Exception {
        var response = IntakeSupport.post(IntakeSupport.port, "/v1/evidence/" + route, raw);
        assertThat(response.statusCode())
                .as("%s %s", route, new String(response.body()))
                .isEqualTo(status);
        return response.body();
    }

    static JsonNode verify(byte[] raw, String kind) {
        var env = JSON.readValue(raw, Envelope.class);
        return JSON.readTree(env.open(kind, IntakeSupport.pairs.get("Platform").getPublic()));
    }

    Map<String, Object> intent(String agent, String action, List<UUID> refs, List<Map<String, String>> args) {
        var body = new HashMap<String, Object>();
        body.put("taskId", task);
        body.put("attemptId", UUID.randomUUID());
        body.put("callee", agent);
        body.put("action", action);
        body.put("upstream", refs);
        body.put("parameters", args);
        body.put("mandate", mandate);
        body.put("retryOf", null);
        return body;
    }

    Map<String, Object> planning() {
        return intent("PlannerAgent", "PLAN", List.of(), List.of(Map.of("required", "A,B,C", "productId", "KB-1")));
    }

    record Call(UUID attempt, String agent, String digest, JsonNode ticket) {}

    Call register(Map<String, Object> body) throws Exception {
        var raw = send("calls", wire(ORCH, "call-intent", body), 200);
        var ticket = verify(raw, "call-ticket");
        assertThat(ticket.get("attemptId").asString())
                .isEqualTo(body.get("attemptId").toString());
        registration = UUID.fromString(ticket.get("eventId").asString());
        return new Call((UUID) body.get("attemptId"), (String) body.get("callee"), sha256(raw), ticket);
    }

    Map<String, Object> output(Call call, List<UUID> used, Map<String, String> content) throws Exception {
        var body = new HashMap<String, Object>();
        body.put("taskId", task);
        body.put("attemptId", call.attempt);
        body.put("ticketDigest", call.digest);
        body.put("used", used);
        body.put("content", content);
        body.put("completedAt", System.currentTimeMillis());
        body.put("merchantReceipt", null);
        if (call.agent.startsWith("Search") && !content.containsKey("error")) {
            String response =
                    "AgentTrust/quote/v1\nOK\n" + content.get("merchantId") + "\nKB-1\n" + content.get("priceMinor");
            body.put(
                    "merchantReceipt",
                    sign(
                            "Merchant",
                            "merchant-receipt",
                            new MerchantReceipt(
                                    1,
                                    task,
                                    call.attempt,
                                    call.agent,
                                    call.digest,
                                    call.ticket.get("requestDigest").asString(),
                                    sha256(response.getBytes()),
                                    (long) body.get("completedAt"))));
        }
        return body;
    }

    byte[] ack(Call c, byte[] raw) throws Exception {
        return wire(
                ORCH,
                "call-ack",
                Map.of("taskId", task, "attemptId", c.attempt, "ticketDigest", c.digest, "resultDigest", sha256(raw)));
    }

    UUID result(byte[] raw) throws Exception {
        var receipt = verify(send("results", raw, 200), "result-receipt");
        assertThat(receipt.get("resultDigest").asString()).isEqualTo(sha256(raw));
        return UUID.fromString(receipt.get("eventId").asString());
    }

    UUID finish(Call c, List<UUID> used, Map<String, String> content, boolean reverse) throws Exception {
        var raw = wire(c.agent, "agent-result", output(c, used, content));
        if (reverse) send("acks", ack(c, raw), 200);
        var id = result(raw);
        if (!reverse) send("acks", ack(c, raw), 200);
        return id;
    }

    void search(boolean reverse) throws Exception {
        plan = finish(register(planning()), List.of(), Map.of("sources", "A,B,C"), reverse);
        for (var m : List.of("A", "B", "C")) {
            var params = Map.of("merchantId", m, "productId", "KB-1");
            var c = register(intent("SearchAgent-" + m, "SEARCH", List.of(plan), List.of(params)));
            int price = switch (m) {
                case "A" -> 45000;
                case "B" -> 46200;
                default -> 47200;
            };
            var id = finish(
                    c, List.of(plan), Map.of("merchantId", m, "productId", "KB-1", "priceMinor", "" + price), reverse);
            quotes.add(id);
            prices.add(Map.of("id", id.toString(), "merchantId", m, "amountMinor", "" + (price + 3600)));
        }
    }

    byte[] end() throws Exception {
        return wire(
                ORCH, "run-end", Map.of("taskId", task, "authorizationId", grant, "status", "COMPLETED", "reason", ""));
    }

    void purchase(boolean reverse, boolean omit, boolean drift) throws Exception {
        search(reverse);
        if (drift) prices.set(1, Map.of("id", quotes.get(1).toString(), "merchantId", "B", "amountMinor", "1"));
        var compare = register(intent("ComparisonAgent", "COMPARE", quotes, prices));
        var delegated = registration;
        var used = new ArrayList<>(quotes);
        if (omit) used.remove(1);
        comparison =
                finish(compare, used, Map.of("selectedId", quotes.getFirst().toString()), reverse);
        var order = register(intent("OrderAgent", "CREATE_ORDER", List.of(comparison), List.of(ORDER)));
        request = finish(order, List.of(comparison), ORDER, reverse);
        registration = delegated;
        send("runs/end", end(), 200);
    }
}
