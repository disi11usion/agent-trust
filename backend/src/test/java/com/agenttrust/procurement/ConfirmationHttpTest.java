package com.agenttrust.procurement;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.agenttrust.evidence.Canonical;
import com.agenttrust.task.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
class ConfirmationHttpTest {
    @Autowired
    ProcurementService service;

    @Autowired
    org.springframework.web.context.WebApplicationContext context;

    @Test
    void exposeLeaseAndCancellationCodes() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        var token = Canonical.hash("test-cookie", UUID.randomUUID());
        var cookie = new jakarta.servlet.http.Cookie("agent_trust_owner", token);
        var owner = Canonical.hash("owner", token);
        var id = service.submit(owner, SearchLoadTest.PURCHASE).task().id();
        assertThatThrownBy(() -> service.confirm(id, owner, 1, STANDARD, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        var path = "/api/tasks/" + id;
        var confirm = "{\"version\":1,\"inputs\":\"STANDARD\"}";
        mvc.perform(post(path + "/recover")
                        .cookie(cookie)
                        .contentType("application/json")
                        .content(confirm))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IN_FLIGHT"));
        mvc.perform(post(path + "/revoke")
                        .cookie(cookie)
                        .contentType("application/json")
                        .content("{\"version\":1}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post(path + "/confirm")
                        .cookie(cookie)
                        .contentType("application/json")
                        .content(confirm))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVOKED"));
    }
}
