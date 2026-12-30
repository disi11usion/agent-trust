package com.agenttrust;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresTest
class MigrationTest {
    @Autowired
    DataSource source;

    @Test
    void refusesToDropDelegationData() throws Exception {
        var schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = source.getConnection();
                var sql = connection.createStatement()) {
            assertEquals("agent_trust_test", connection.getCatalog());
            sql.execute("create schema " + schema);
            try {
                connection.setSchema(schema);
                Flyway.configure()
                        .dataSource(source)
                        .schemas(schema)
                        .target("24")
                        .load()
                        .migrate();
                sql.execute("""
 insert into tasks (user_id,original_request,domain_id) values ('fixture','sample','agent-trust-60');
 insert into user_intents(task_id,version,intent_type,domain_id,limits) select id,1,'DECLARED',domain_id,'{}' from tasks;
 insert into authorizations(task_id,user_id,version,intent_version,allowed_actions,expires_at,domain_id,limits)
 select id,user_id,1,1,'{}',now()+interval '1 hour',domain_id,'{}' from tasks;
 insert into delegations(task_id,authorization_version,agent_id,effective_actions,delegable_actions)
 select id,1,'fixture','{}','{}' from tasks
 """);
                var flyway =
                        Flyway.configure().dataSource(source).schemas(schema).load();
                var error = assertThrows(FlywayException.class, flyway::migrate);
                assertTrue(error.getMessage().contains("Unexpected delegation data"));
                try (var rows = sql.executeQuery("select count(*) from delegations")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                }
            } finally {
                connection.setSchema("public");
                sql.execute("drop schema " + schema + " cascade");
            }
        }
    }

    @Test
    void upgradeFromLegacySchema() throws Exception {
        var schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = source.getConnection();
                var sql = connection.createStatement()) {
            assertEquals("agent_trust_test", connection.getCatalog());
            sql.execute("create schema " + schema);
            try {
                connection.setSchema(schema);

                Flyway.configure()
                        .dataSource(source)
                        .schemas(schema)
                        .target("18")
                        .load()
                        .migrate();
                sql.execute("""
 insert into tasks (user_id,original_request,domain_id) values ('fixture','sample','procurement-v1'),('fixture','sample','scheduling-v1');
 insert into execution_events(task_id,event_no,attempt_id,agent_id,event_type,action,status)
 select id,1,gen_random_uuid(),'fixture','ROOT','ROOT','CREATED' from tasks
 """);
                var flyway =
                        Flyway.configure().dataSource(source).schemas(schema).load();
                flyway.migrate();
                flyway.validate();
                try (var rows = sql.executeQuery("select count(*) from tasks")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
                try (var rows = sql.executeQuery("""
                        select to_regclass('orders') is null
                          and to_regclass('evidence_rejections') is null
                          and to_regclass('task_mandates') is not null
                          and to_regclass('agent_contracts') is not null
                        """)) {
                    assertTrue(rows.next());
                    assertTrue(rows.getBoolean(1));
                }
                try (var rows = sql.executeQuery(
                        "select count(*) from pg_constraint where conrelid='task_mandates'::regclass and starts_with(conname,'procurement_')")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
                try (var rows = sql.executeQuery(
                        "select to_regclass('delegations') is null and to_regclass('execution_events_agent_time_idx') is null and not exists(select 1 from pg_attribute where attrelid='execution_events'::regclass and attname='delegation_id')")) {
                    assertTrue(rows.next());
                    assertTrue(rows.getBoolean(1));
                }
            } finally {
                connection.setSchema("public");
                sql.execute("drop schema " + schema + " cascade");
            }
        }
    }
}
