package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.LedgerRepository;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=36",
            "spring.datasource.hikari.minimum-idle=1",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
abstract class EvidenceTestSupport {
    static final String PURCHASE = "比较三家商户，购买最低价的同款机械键盘，预算500元";
    final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    ProcurementDomain procurement;

    @Autowired
    LedgerRepository ledger;

    CriticalGateway.Outcome run(String text, Scenario inputs) {
        return service.confirm(service.submit(user, text).task().id(), user, 1, inputs);
    }
}
