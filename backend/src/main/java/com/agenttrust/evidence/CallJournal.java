package com.agenttrust.evidence;

import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Commit before dispatch without borrowing a second connection from the potentially full workflow pool. */
@Service
public final class CallJournal implements AutoCloseable {
    private record PendingRoot(UUID id) {}

    private final HikariDataSource pool;
    private final TransactionTemplate transaction;
    private final CallStartRepository independent;
    private final CallStartRepository local;

    private final ConfirmationRepository confirmations;
    private final ConfirmationRepository independentConfirmations;

    public CallJournal(
            DataSourceProperties properties, CallStartRepository local, ConfirmationRepository confirmations) {
        this.confirmations = confirmations;
        this.local = local;
        pool = properties
                .initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
        pool.setPoolName("call-starts");
        pool.setMaximumPoolSize(2);
        pool.setMinimumIdle(0);
        pool.setConnectionTimeout(5000);
        transaction = new TransactionTemplate(new JdbcTransactionManager(pool));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(5);
        independent = new CallStartRepository(JdbcClient.create(pool));
        independentConfirmations = new ConfirmationRepository(JdbcClient.create(pool));
    }

    void createdRoot(UUID root) {
        TransactionSynchronizationManager.bindSynchronizedResource(new PendingRoot(root), Boolean.TRUE);
    }

    public void claim(ConfirmationRepository.Run run) {
        if (TransactionSynchronizationManager.hasResource(new PendingRoot(run.rootEventId()))) {
            confirmations.claim(run);
            return;
        }
        transaction.executeWithoutResult(_ -> independentConfirmations.claim(run));
    }

    void record(RejectedAttempt rejection) {
        if (TransactionSynchronizationManager.hasResource(new PendingRoot(rejection.rootEventId()))) {
            local.append(rejection);
            return;
        }
        transaction.executeWithoutResult(_ -> independent.append(rejection));
    }

    void record(CallStart start) {
        // A caller composing submission and confirmation in one transaction has no durable task yet.
        // Its starts must share the lifetime of the ROOT, never wait on its own uncommitted FK.
        if (TransactionSynchronizationManager.hasResource(new PendingRoot(start.rootEventId()))) {
            local.append(start);
            return;
        }
        transaction.executeWithoutResult(_ -> independent.append(start));
    }

    @Override
    public void close() {
        pool.close();
    }
}
