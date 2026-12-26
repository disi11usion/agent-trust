package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.agenttrust.PostgresTest;
import com.agenttrust.persistence.EventRepository.EventRow;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.Registry.Denied;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@PostgresTest
@Transactional
class VerifiedHeadsDatabaseTest {
    @Autowired
    JdbcClient jdbc;

    private EvidenceJournal journal;
    private TaskHistory history;
    private final String owner = UUID.randomUUID().toString();

    @BeforeEach
    void create(@Autowired EvidenceJournal source) {
        journal = new EvidenceJournal(
                source.tasks(),
                source.events(),
                source.grants(),
                source.registry(),
                spy(source.keys()),
                spy(source.anchors()),
                source.clients());
        history = new TaskHistory(journal, UUID.randomUUID(), owner);
        journal.tasks().create(history.task, owner, "Input");
        append("ROOT", null);
    }

    private void append(String kind, UUID parent) {
        history.append(
                kind,
                "USER",
                kind,
                parent,
                UUID.randomUUID(),
                obj(kv("owner", owner), kv("originalRequest", "Input")),
                obj(),
                null,
                e -> sign(journal.keys(), "mandate", obj(kv("taskId", history.task))));
    }

    @Test
    void onlyNewHeadsNeedVerificationButEveryLoadChecksAnchors() {
        assertLoads();
        verify(journal.keys()).verify(anyString(), anyString(), anyString());
        append("REQUEST", history.root().id());
        assertLoads();
        assertLoads();
        verify(journal.keys(), times(2)).verify(anyString(), anyString(), anyString());
        verify(journal.anchors(), times(3)).check(eq(history.task), anyList());
    }

    @Test
    void warmCacheStillRejectsChangesToTheFirstEvent() {
        append("REQUEST", history.root().id());
        assertLoads();
        var rows = journal.events().history(List.of(history.task));
        var first = rows.getFirst();
        replace(first, "Mallory", first.keyId(), first.signature());
        replace(first, first.event().agentId(), first.keyId(), rows.getLast().signature());
        replace(first, first.event().agentId(), "0".repeat(64), first.signature());
    }

    private void replace(EventRow row, String agent, String key, String signature) {
        update(row.event().id(), agent, key, signature);
        assertUntrusted();
        update(row.event().id(), row.event().agentId(), row.keyId(), row.signature());
        assertLoads();
    }

    private void update(UUID id, String agent, String key, String signature) {
        assertThat(jdbc.sql("""
                        UPDATE execution_events SET agent_id=:agent, key_id=:key, signature=:signature
                        WHERE id=:id
                        """)
                        .param("id", id)
                        .param("agent", agent)
                        .param("key", key)
                        .param("signature", signature)
                        .update())
                .isOne();
    }

    @Test
    void rewrittenDigestsRequireFreshVerificationOnEveryAttempt() {
        append("REQUEST", history.root().id());
        assertLoads();
        var last = history.all.getLast();
        var e = last.event();
        var forged = new EvidenceEvent(
                e.id(),
                e.taskId(),
                e.eventNo(),
                e.parentEventId(),
                e.attemptId(),
                e.authorizationVersion(),
                "Mallory",
                e.eventType(),
                e.action(),
                e.sourceType(),
                e.input(),
                e.output(),
                e.at());
        var hash = forged.hash();
        var head = EvidenceEvent.head(history.root().historyHash(), hash, last.response());
        assertThat(jdbc.sql(
                                "UPDATE execution_events SET agent_id='Mallory', event_hash=:hash, history_hash=:head WHERE id=:id")
                        .param("hash", hash)
                        .param("head", head)
                        .param("id", e.id())
                        .update())
                .isOne();
        assertThat(jdbc.sql("UPDATE tasks SET signed_head=:head WHERE id=:task")
                        .param("head", head)
                        .param("task", history.task)
                        .update())
                .isOne();
        assertUntrusted();
        assertUntrusted();
        verify(journal.keys(), times(2)).verify(eq(journal.keys().keyId), eq(head), anyString());
    }

    private void assertLoads() {
        assertThat(journal.load(history.task, owner, false).head()).isEqualTo(history.head());
    }

    private void assertUntrusted() {
        assertThatThrownBy(() -> journal.load(history.task, owner, false))
                .isInstanceOf(Denied.class)
                .hasMessage("UNTRUSTED_EVIDENCE");
    }
}
