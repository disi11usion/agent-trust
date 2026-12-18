package com.agenttrust.recovery;

import com.agenttrust.evidence.CallStartRepository;
import com.agenttrust.procurement.LedgerRepository;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.scheduling.SchedulingService;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.TraceService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=2",
            "spring.datasource.hikari.connection-timeout=2000",
            "agenttrust.keys=ephemeral-test"
        })
abstract class CallJournalTestSupport {
    static final String PURCHASE = "比较两家商户，购买最低价的同款机械键盘，预算500元";
    final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    SchedulingService scheduling;

    @Autowired
    CallHistory history;

    @Autowired
    CallStartRepository starts;

    @Autowired
    TraceService traces;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;
}
