package com.agenttrust.trace;

import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.demo.Scenario;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

abstract class TraceTestSupport extends EvidenceTestSupport {
    @Autowired
    EvidenceRepository evidence;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    CriticalGateway.Outcome run(Scenario inputs) {
        return run(PURCHASE, inputs);
    }

    int payments(UUID task) {
        return jdbc.sql("SELECT count(*) FROM mock_payments WHERE task_id=:task")
                .param("task", task)
                .query(Integer.class)
                .single();
    }
}
