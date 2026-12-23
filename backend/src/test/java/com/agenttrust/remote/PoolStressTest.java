package com.agenttrust.remote;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Hold all eight transactions open at the barrier, so no connection can be reused. */
@Tag("stress")
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "agenttrust.evidence.port=0"
        })
class PoolStressTest {
    @Autowired
    JdbcClient db;

    @Autowired
    TransactionTemplate tx;

    @Test
    void independentSessionsSerializeOneRegistration() throws Exception {
        var barrier = new CyclicBarrier(8);
        var task = UUID.randomUUID();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new ArrayList<Future<int[]>>();
            for (int i = 0; i < 8; i++)
                jobs.add(threads.submit(() -> tx.execute(_ -> {
                    int pid = db.sql("select pg_backend_pid() where current_database()='agent_trust_test'")
                            .query(Integer.class)
                            .single();
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                    int count = db.sql(
                                    "insert into tasks(id,user_id,original_request,domain_id) values(:t,'test','test','agent-trust-60') on conflict do nothing")
                            .param("t", task)
                            .update();
                    return new int[] {pid, count};
                })));
            var ids = new HashSet<Integer>();
            int inserts = 0;
            for (var job : jobs) {
                var r = job.get(20, TimeUnit.SECONDS);
                ids.add(r[0]);
                inserts += r[1];
            }
            assertEquals(8, ids.size());
            assertEquals(1, inserts);
        } finally {
            db.sql("delete from tasks where id=:id and user_id='test'")
                    .param("id", task)
                    .update();
        }
    }
}
