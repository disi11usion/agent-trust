package com.agenttrust;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "agenttrust.evidence.port=0"
        })
class MigrationTest {
    @Autowired
    DataSource source;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void migrate(boolean upgrade) throws Exception {
        var schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = source.getConnection();
                var sql = connection.createStatement()) {
            assertEquals("agent_trust_test", connection.getCatalog());
            sql.execute("create schema " + schema);
            try {
                connection.setSchema(schema);
                if (upgrade) {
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
                }
                var flyway =
                        Flyway.configure().dataSource(source).schemas(schema).load();
                flyway.migrate();
                flyway.validate();
                try (var rows = sql.executeQuery("select count(*) from tasks")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
                try (var rows = sql.executeQuery(
                        "select to_regclass('orders') is null and to_regclass('task_mandates') is not null and to_regclass('agent_contracts') is not null")) {
                    assertTrue(rows.next());
                    assertTrue(rows.getBoolean(1));
                }
                try (var rows = sql.executeQuery(
                        "select count(*) from pg_constraint where conrelid='task_mandates'::regclass and starts_with(conname,'procurement_')")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
            } finally {
                connection.setSchema("public");
                sql.execute("drop schema " + schema + " cascade");
            }
        }
    }
}
