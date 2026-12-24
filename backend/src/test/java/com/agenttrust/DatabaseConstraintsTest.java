package com.agenttrust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "logging.level.com.agenttrust.shared.ApiExceptionHandler=OFF"
        })
@Import(BackendIntegrationTest.FailureEndpoint.class)
class DatabaseConstraintsTest {
    @Autowired
    JdbcClient jdbc;

    @Test
    @Transactional
    void rejectsCrossTaskParent() {
        UUID parent = addEvent(addTask(), null);
        UUID otherTask = addTask();
        assertThatThrownBy(() -> addEvent(otherTask, parent))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo("23503"));
    }

    @Test
    @Transactional
    void rejectsDuplicateEventNumberWithinTask() {
        UUID task = addTask();
        addEvent(task, null);
        assertThatThrownBy(() -> addEvent(task, null)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @Transactional
    void intentDomainMustMatchItsTask() {
        UUID task = addTask();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO user_intents (task_id, domain_id, version, intent_type, limits)
                        VALUES (:task, 'other', 1, 'DECLARED', '{}')
                        """).param("task", task).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID addTask() {
        return jdbc.sql("""
                INSERT INTO tasks (user_id, original_request, domain_id)
                VALUES ('owner', 'example', 'agent-trust-60') RETURNING id
                """).query(UUID.class).single();
    }

    private UUID addEvent(UUID task, UUID parent) {
        return jdbc.sql("""
                INSERT INTO execution_events(id,task_id,event_no,parent_event_id,attempt_id,agent_id,event_type,action,status,root_event_id,source_type,schema_version,event_hash,history_hash,key_id,signature,signed_reply)
                VALUES (:id,:task,1,:parent,gen_random_uuid(),'runtime',case when cast(:parent as uuid) is null then 'ROOT' else 'REQUEST' end,'CREATE','RECORDED',coalesce(cast(:parent as uuid),:id),'SIGNED',4,repeat('a',64),repeat('a',64),'fixture','fixture','{}')
                RETURNING id
                """)
                .param("task", task)
                .param("parent", parent)
                .param("id", UUID.randomUUID())
                .query(UUID.class)
                .single();
    }
}
