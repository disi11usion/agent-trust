package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=36",
            "spring.datasource.hikari.minimum-idle=1",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
abstract class AuthorizationTestSupport {
    static final String SEARCH = "比较两家商户，仅查询同款机械键盘价格";
    static final String AMBIGUOUS = "比较三家商户，同款机械键盘，合理就行";
    final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TaskRepository tasks;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    DecisionRepository decisionStore;

    @Autowired
    TraceService traces;

    @Autowired
    JdbcClient jdbc;

    CriticalGateway.Outcome run(String text, Scenario inputs) {
        var proposal = service.submit(user, text);
        assertThat(proposal.actions()).containsExactly("SEARCH", "COMPARE");
        assertThat(proposal.intent().limits()).doesNotContainKey("maxBudgetMinor");
        assertThat(traces.history(proposal.task().id(), user).proposal()).isEqualTo(proposal);
        return service.confirm(proposal.task().id(), user, proposal.version(), inputs);
    }

    void effects(UUID task, int orders, int payments) {
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:task")
                        .param("task", task)
                        .query(Integer.class)
                        .single())
                .isEqualTo(orders);
        assertThat(jdbc.sql("SELECT count(*) FROM mock_payments WHERE task_id=:task")
                        .param("task", task)
                        .query(Integer.class)
                        .single())
                .isEqualTo(payments);
    }

    CriticalGateway.Outcome approve(CriticalGateway.Outcome request) {
        var hash = traces.review(request.eventId(), user).report().requestHash();
        return service.approve(request.taskId(), user, 2, request.eventId(), hash);
    }
}
