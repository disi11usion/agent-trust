package com.agenttrust.remote;

import static com.agenttrust.remote.PurchaseDriver.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class SettlementFlowTest extends ExternalSupport {
    @Test
    void v58MandateOwnsItsEndAndOlderEndCannotCloseIt() throws Exception {
        var path = submit();
        var issued = api(path + "/confirm", Map.of("inputs", "STANDARD", "version", 1), 200);
        var d = peer(issued);
        var m = verify(Base64.getDecoder().decode(issued.get("mandate").asString()), "mandate");
        assertThat(m.path("intakeVersion").asInt()).isEqualTo(58);
        var id = m.get("mandateId").asString();
        assertThat(api(path + "/graph", null, 200)
                        .at("/events/0/output/intakeVersion")
                        .asString())
                .isEqualTo("58");
        var end = new HashMap<String, Object>(
                Map.of("taskId", d.task, "authorizationId", d.grant, "status", "COMPLETED", "reason", ""));
        send("runs/end", wire(ORCH, "run-end", end), 403);
        end.put("mandateId", UUID.randomUUID());
        send("runs/end", wire(ORCH, "run-end", end), 409);
        end.put("mandateId", id);
        var raw = wire(ORCH, "run-end", end);
        assertThat(send("runs/end", raw, 200)).isEqualTo(send("runs/end", raw, 200));
        var g = api(path + "/graph", null, 200);
        assertThat(g.at("/run/mandateId").asString()).isEqualTo(id);
        assertThat(g.at("/run/state").asString()).isEqualTo("ENDED");
        assertThat(g.get("events").size()).isEqualTo(3);
    }
}
