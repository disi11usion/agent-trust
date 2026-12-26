package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

import com.agenttrust.PostgresTest;
import com.agenttrust.evidence.HistoryAnchors;
import com.agenttrust.persistence.AuthorizationRepository.Grant;
import com.agenttrust.persistence.ManifestRepository;
import com.agenttrust.persistence.TaskRepository.Summary;
import com.agenttrust.protocol.Registry.Denied;
import com.agenttrust.trace.TaskQueryService;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;

@PostgresTest
class JournalDatabaseTest {
    @Autowired
    EvidenceJournal journal;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    TaskQueryService queries;

    @Autowired
    ManifestRepository manifests;

    @MockitoSpyBean
    JdbcClient jdbc;

    private final String owner = UUID.randomUUID().toString();
    private final String request = "Input ' :name ? ; --";

    @Test
    @Transactional
    void cancelledHistoryQueryIsNotCorruption() {
        var h = create();
        doAnswer(call -> jdbc.sql("SELECT pg_sleep(1)").query().singleRow())
                .when(jdbc)
                .sql(contains("execution_events"));
        jdbc.sql("SET LOCAL statement_timeout = '20ms'").update();
        assertThatThrownBy(() -> journal.load(h.task, owner, false))
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasStackTraceContaining("statement timeout");
    }

    @Test
    @Transactional
    void missingMirrorIsUnavailableButAlteredMirrorIsUntrusted(@TempDir Path dir) throws Exception {
        var h = create();
        var pin = new HistoryAnchors.Pin(h.task, 1, h.head()).line();
        var guard = Files.createDirectory(dir.resolve("guard"));
        Files.writeString(guard.resolve("0.pins"), pin);
        var mirror = Files.writeString(dir.resolve("mirror"), pin);
        var checked = new EvidenceJournal(
                journal.tasks(),
                journal.events(),
                journal.grants(),
                journal.registry(),
                journal.keys(),
                new HistoryAnchors(mirror.toString(), guard.toString(), false),
                journal.clients());
        Files.writeString(mirror, "altered");
        assertThatThrownBy(() -> checked.load(h.task, owner, false))
                .isInstanceOf(Denied.class)
                .hasMessage("UNTRUSTED_EVIDENCE");
        Files.delete(mirror);
        assertThatThrownBy(() -> checked.load(h.task, owner, false)).isInstanceOf(java.io.UncheckedIOException.class);
    }

    @Test
    void transactionFailureAbortsHistoryAndRollsBack() {
        assertThatThrownBy(() -> tx.executeWithoutResult(_ -> {
                    var h = create();
                    doThrow(new org.springframework.transaction.TransactionSystemException("secret"))
                            .when(jdbc)
                            .sql(contains("execution_events"));
                    journal.load(h.task, owner, false);
                }))
                .isInstanceOf(org.springframework.transaction.TransactionSystemException.class);
        assertThat(queries.recent(owner)).isEmpty();
    }

    @Test
    void explicitCancellationAbortsTheTransaction() {
        assertThatThrownBy(() -> tx.executeWithoutResult(_ -> {
                    create();
                    jdbc.sql("SELECT pg_cancel_backend(pg_backend_pid()), pg_sleep(1)")
                            .query()
                            .singleRow();
                }))
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasStackTraceContaining("user request");
        assertThat(queries.recent(owner)).isEmpty();
    }

    @Test
    void identityLockIsHeldUntilTransactionEnd() {
        var independent = new TransactionTemplate(tx.getTransactionManager());
        independent.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> {
            assertThat(manifests.lockAndRead(owner)).isEmpty();
            var acquired = independent.execute(_ -> tryLock());
            assertThat(acquired).isFalse();
            status.setRollbackOnly();
        });
        var acquired = independent.execute(_ -> tryLock());
        assertThat(acquired).isTrue();
    }

    private boolean tryLock() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtextextended(:name,60))")
                .param("name", owner)
                .query(Boolean.class)
                .single();
    }

    @Test
    @Transactional
    void participantReadAndGrantWriteDoNotGrowWithTheCatalog() {
        var h = create();
        var catalog = new TreeMap<String, String>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 13; i++) {
            var agent = "Agent" + i + owner.replace("-", "");
            var digest = hash(agent);
            manifests.save(agent, digest, encode(new byte[] {1}), new byte[] {2}, now, now + 60000);
            catalog.put(agent, digest);
        }
        clearInvocations(jdbc);
        assertThat(manifests.participants(catalog.keySet())).hasSize(13);
        verify(jdbc, times(1)).sql(anyString());
        clearInvocations(jdbc);
        var grant = new Grant(
                UUID.randomUUID(), h.task, owner, 1, 1, hash("declaration"), List.of("REPORT"), now + 60000, "{}");
        journal.grants()
                .save(
                        grant,
                        catalog,
                        catalog.keySet().stream()
                                .collect(java.util.stream.Collectors.toMap(
                                        name -> name, name -> encode(new byte[] {2}))));
        verify(jdbc, times(4)).sql(anyString());
        assertThat(journal.grants().contracts(List.of(h.task))).hasSize(13).allSatisfy(r -> {
            assertThat(r.digest()).isEqualTo(catalog.get(r.agentId()));
            assertThat(r.frozenManifest()).containsExactly(2);
            assertThat(r.firstBody()).isNull();
        });
        assertThat(journal.grants().grants(List.of(h.task)))
                .singleElement()
                .satisfies(g -> assertThat(g.actions()).containsExactly("REPORT"));
    }

    private TaskHistory create() {
        var h = new TaskHistory(journal, UUID.randomUUID(), owner);
        journal.tasks().create(h.task, owner, request);
        h.append(
                "ROOT",
                "USER",
                "ROOT",
                null,
                UUID.randomUUID(),
                obj(kv("owner", owner), kv("originalRequest", request)),
                obj(),
                null,
                e -> sign(journal.keys(), "mandate", obj(kv("taskId", h.task))));
        return h;
    }

    @Test
    @Transactional
    void anchorBatchesVerifyEveryTaskInFiveStatementsPerBatch(@TempDir Path dir) throws Exception {
        var pins = new LinkedHashMap<UUID, HistoryAnchors.Pin>();
        for (int i = 0; i < 17; i++) {
            var h = create();
            pins.put(h.task, new HistoryAnchors.Pin(h.task, 1, h.head()));
        }
        var manifest = Files.write(
                dir.resolve("anchors"),
                pins.values().stream().map(HistoryAnchors.Pin::line).toList());
        var batch = new EvidenceJournal(
                journal.tasks(),
                journal.events(),
                journal.grants(),
                journal.registry(),
                journal.keys(),
                new HistoryAnchors(manifest.toString()),
                journal.clients());
        var witness = new HistoryWitness(batch);
        clearInvocations(jdbc);
        assertThat(witness.inspect(false)).isEqualTo(pins);
        verify(jdbc, times(10)).sql(anyString());
        jdbc.sql("UPDATE tasks SET original_request='tampered' WHERE id=:task")
                .param("task", pins.lastEntry().getKey())
                .update();
        assertThatThrownBy(() -> witness.inspect(false))
                .isInstanceOf(Denied.class)
                .hasMessage("UNTRUSTED_EVIDENCE");
    }

    @Test
    void rollbackCoversEventHeadAndBulkSalts() {
        tx.executeWithoutResult(status -> {
            var h = create();
            assertThat(queries.recent(owner)).containsExactly(new Summary(h.task, request));
            assertThat(journal.load(h.task, owner, true).head()).isEqualTo(h.head());
            assertThatThrownBy(() -> journal.load(h.task, "other", false))
                    .isInstanceOf(Denied.class)
                    .hasMessage("TASK");
            byte[] first = new byte[32], second = new byte[32];
            Arrays.fill(second, (byte) 255);
            clearInvocations(jdbc);
            journal.events().saveSalts(h.task, h.root().id(), Map.of("one", first, "two", second));
            verify(jdbc, times(1)).sql(anyString());
            var salts = journal.events().salts(Set.of(h.task));
            assertThat(salts)
                    .hasSize(2)
                    .allSatisfy(s -> assertThat(s.salt()).isEqualTo(s.field().equals("one") ? first : second));
            status.setRollbackOnly();
        });
        assertThat(queries.recent(owner)).isEmpty();
    }

    @Test
    void taskReadChecksOwnershipInsideAReadOnlySnapshot() {
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                            .isTrue();
                    assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())
                            .isEqualTo(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
                    return call.callRealMethod();
                })
                .when(jdbc)
                .sql(anyString());
        assertThatThrownBy(() -> queries.view(UUID.randomUUID(), owner))
                .isInstanceOf(Denied.class)
                .hasMessage("TASK");
        verify(jdbc).sql(anyString());
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }
}
