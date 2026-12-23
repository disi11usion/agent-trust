package com.agenttrust.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** The second domain runs through the same schema, recorder, verifier, reconstruction and gateway. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
abstract class SchedulingTestSupport {
    static final String TWO = "为ann,bob预约一个30分钟会议";
    static final String THREE = "为ann,bob,cai预约一个30分钟会议";
    final String user = UUID.randomUUID().toString();

    @Autowired
    SchedulingService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    TaskRepository tasks;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    BookingRepository bookings;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    CriticalGateway gateway;

    @Autowired
    com.agenttrust.evidence.PlatformKeys keys;

    @Autowired
    SchedulingDomain domain;

    com.agenttrust.gateway.CriticalGateway.Outcome run(String text, SchedulingService.Scenario inputs) {
        var proposal = service.submit(user, text);
        assertThat(proposal.task().domainId()).isEqualTo(SchedulingDomain.ID);
        assertThat(proposal.actions()).containsExactly("LOOKUP", "SCHEDULE", "BOOK_MEETING");
        return service.confirm(proposal.task().id(), user, 1, inputs);
    }
}
