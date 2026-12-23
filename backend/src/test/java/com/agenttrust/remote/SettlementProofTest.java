package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.PurchaseDriver.*;
import static com.agenttrust.remote.SettlementWire.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class SettlementProofTest extends ExternalSupport {
    PurchaseDriver prepared() throws Exception {
        var d = peer(api(submit() + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        d.search(false);
        d.comparison = d.finish(
                d.register(d.intent("ComparisonAgent", "COMPARE", d.quotes, d.prices)),
                d.quotes,
                Map.of("selectedId", d.quotes.getFirst().toString()),
                false);
        d.request = d.finish(
                d.register(d.intent("OrderAgent", "CREATE_ORDER", List.of(d.comparison), List.of(ORDER))),
                List.of(d.comparison),
                ORDER,
                false);
        return d;
    }

    byte[] query(PurchaseDriver d, Call c) throws Exception {
        return wire(
                "Merchant",
                "conclusion-request",
                new Query(
                        d.task,
                        c.attempt(),
                        d.request,
                        c.digest(),
                        c.ticket().get("requestDigest").asString(),
                        UUID.randomUUID()));
    }

    byte[] receipt(PurchaseDriver d, Call c, byte[] proof, UUID id) throws Exception {
        return wire(
                "Merchant",
                "execution-receipt",
                new Execution(
                        d.task,
                        c.attempt(),
                        d.request,
                        c.digest(),
                        c.ticket().get("requestDigest").asString(),
                        d.grant,
                        1,
                        "EXEC_ORDER",
                        sha256(proof),
                        ORDER,
                        id,
                        System.currentTimeMillis()));
    }

    @Test
    void bindReplayAndLateReceiptEvenAfterRevocation() throws Exception {
        var d = prepared();
        var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
        var q = query(d, c);
        var signed = send("conclusions", q, 200);
        assertThat(verify(signed, "conclusion").get("value").asString()).isEqualTo("TRUSTED");
        var raw = receipt(d, c, signed, UUID.randomUUID());
        assertThat(send("conclusions", q, 200)).isEqualTo(signed);
        for (int i = 0; i < 2; i++) verify(send("conclusions", query(d, c), 200), "conclusion");
        send("conclusions", query(d, c), 429);
        send("runs/end", d.end(), 200);
        api("/" + d.task + "/revoke", Map.of("version", 1), 200);
        assertThat(api("/" + d.task + "/graph", null, 200)
                        .at("/run/possiblyExecuted")
                        .asBoolean())
                .isTrue();
        var ack = send("executions", raw, 200);
        assertThat(verify(ack, "execution-ack").get("receiptDigest").asString()).isEqualTo(sha256(raw));
        assertThat(send("executions", raw, 200)).isEqualTo(ack);
        var g = api("/" + d.task + "/graph", null, 200);
        assertThat(g.at("/run/executions/0/state").asString()).isEqualTo("EXECUTED");
        assertThat(g.at("/run/executions/0/afterRevocation").asBoolean()).isTrue();
        assertThat(g.at("/run/possiblyExecuted").asBoolean()).isFalse();
        assertThat(g.at("/integrity/trusted").asBoolean()).isTrue();
    }

    @Test
    void damagedHistoryGetsDetachedSignedDenial() throws Exception {
        var d = prepared();
        var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
        var count = events.events(d.task, Long.MAX_VALUE).size();
        jdbc.sql("UPDATE execution_events SET signature='BAD' WHERE id=:id")
                .param("id", d.request)
                .update();
        var q = query(d, c);
        var answer = send("conclusions", q, 200);
        var denial = verify(answer, "conclusion");
        assertThat(denial.get("value").asString()).isEqualTo("DEVIATION");
        assertThat(denial.get("reasonCode").asString()).isEqualTo("UNTRUSTED_EVIDENCE");
        assertThat(send("conclusions", q, 200)).isEqualTo(answer);
        assertThat(events.events(d.task, Long.MAX_VALUE)).hasSize(count);
    }

    @Test
    void paymentAuthorizationReusesOnlyItsOwnLiveCredential() throws Exception {
        var d = prepared();
        var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
        var proof = send("conclusions", query(d, c), 200);
        var id = UUID.randomUUID();
        var ack = verify(send("executions", receipt(d, c, proof, id), 200), "execution-ack");
        var source = UUID.fromString(ack.get("eventId").asString());
        var params = new TreeMap<>(ORDER);
        params.put("orderId", id.toString());
        var pay = d.register(d.intent("PaymentAgent", "PAY", List.of(source), List.of(params)));
        var event = d.finish(pay, List.of(source), params, false);
        send("runs/end", d.end(), 200);
        var path = "/events/" + event + "/execute";
        var issued = api(path, Map.of(), 200);
        assertThat(api(path, Map.of(), 200)).isEqualTo(issued);
        var data = verify(Base64.getDecoder().decode(issued.get("mandate").asString()), "mandate");
        assertThat(data.get("target").asString()).isEqualTo(event.toString());
        assertThat(data.get("purpose").asString()).isEqualTo("PAYMENT");
        var second = peer(issued);
        var ticket = second.register(second.intent("Merchant", "EXEC_PAY", List.of(event), List.of(params)));
        assertThat(ticket.ticket().get("inScope").asBoolean()).isTrue();
        send("runs/end", second.end(), 200);
        assertThat(api("/" + d.task + "/graph", null, 200).at("/run/state").asString())
                .isEqualTo("ENDED");
        assertThat(events.events(d.task, Long.MAX_VALUE))
                .filteredOn(e -> e.eventType().name().equals("RUN_END"))
                .hasSize(2);
        assertThat(jdbc.sql("""
                UPDATE procurement_mandates SET envelope=envelope||decode('20','hex')
                WHERE task_id=:task AND payment_request_id=:event
                """).param("task", d.task).param("event", event).update())
                .isOne();
        var graph = api("/" + d.task + "/graph", null, 200);
        assertThat(graph.at("/integrity/trusted").asBoolean(true)).isFalse();
        assertThat(graph.at("/run/expiresAt").asLong())
                .isEqualTo(data.get("expiresAt").asLong());
        assertThat(graph.get("run").hasNonNull("paymentAssessment")).isFalse();
        api(path, Map.of(), 409);
    }

    @Test
    void alteredRegistrationOrCachedConclusionNeverReturnsAuthority() throws Exception {
        for (boolean ticket : List.of(false, true)) {
            var d = prepared();
            var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
            var q = query(d, c);
            if (!ticket) send("conclusions", q, 200);
            var before = events.events(d.task, Long.MAX_VALUE).size();
            String sql = ticket
                    ? "UPDATE evidence_messages SET response=decode('00','hex') WHERE attempt_id=:id AND kind='call-intent'"
                    : "UPDATE settlement_conclusions SET response=decode('00','hex') WHERE attempt_id=:id";
            assertThat(jdbc.sql(sql).param("id", c.attempt()).update()).isOne();
            var denial = verify(send("conclusions", q, 200), "conclusion");
            assertThat(denial.get("reasonCode").asString()).isEqualTo("UNTRUSTED_EVIDENCE");
            assertThat(denial.get("value").asString()).isEqualTo("DEVIATION");
            assertThat(events.events(d.task, Long.MAX_VALUE)).hasSize(before);
        }
    }

    @Test
    void openCallsBlockIssuanceWithoutRewritingAnEarlierAssessment() throws Exception {
        var d = prepared();
        var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
        d.register(d.intent(
                "SearchAgent-B", "SEARCH", List.of(d.plan), List.of(Map.of("merchantId", "B", "productId", "KB-1"))));
        var run = api("/" + d.task + "/graph", null, 200).get("run");
        assertThat(run.at("/assessment/decision").asString()).isEqualTo("ALLOW");
        assertThat(run.get("gaps").toString()).contains("PENDING");
        assertThat(verify(send("conclusions", query(d, c), 200), "conclusion")
                        .get("value")
                        .asString())
                .isEqualTo("INCOMPLETE");
    }

    @Test
    void anExecutionIdCannotBeUsedTwiceAcrossTasks() throws Exception {
        var id = UUID.randomUUID();
        for (int status : List.of(200, 409)) {
            var d = prepared();
            var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
            var conclusion = send("conclusions", query(d, c), 200);
            var raw = receipt(d, c, conclusion, id);
            if (status == 409) reject("executions", raw, 409, "EXECUTION_CONFLICT");
            else send("executions", raw, 200);
        }
    }

    @Test
    void disputedExecutionIsVerifiedAndCannotSupportNewAuthority() throws Exception {
        var d = prepared();
        var c = d.register(d.intent("Merchant", "EXEC_ORDER", List.of(d.request), List.of(ORDER)));
        var conclusion = send("conclusions", query(d, c), 200);
        send("executions", receipt(d, c, conclusion, UUID.randomUUID()), 200);
        send("executions", receipt(d, c, conclusion, UUID.randomUUID()), 409);
        assertThat(verify(send("conclusions", query(d, c), 200), "conclusion")
                        .get("value")
                        .asString())
                .isEqualTo("DEVIATION");
        jdbc.sql("UPDATE settlement_conflicts SET receipt=decode('01','hex') WHERE task_id=:id")
                .param("id", d.task)
                .update();
        assertThat(api("/" + d.task + "/graph", null, 200)
                        .at("/integrity/trusted")
                        .asBoolean())
                .isFalse();
    }
}
