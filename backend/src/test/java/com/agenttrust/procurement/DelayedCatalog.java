package com.agenttrust.procurement;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.procurement.ProcurementAgents.*;
import com.agenttrust.runtime.QueryTool;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only the first A call waits. Never interact with the database on a tool thread. */
final class DelayedCatalog implements QueryTool<Query, Quote>, AutoCloseable {
    enum Mode {
        DELAY,
        TIMEOUT,
        LATE
    }

    final Mode mode;
    final CountDownLatch entered = new CountDownLatch(1),
            others = new CountDownLatch(2),
            release = new CountDownLatch(1);
    final Set<UUID> attempts = ConcurrentHashMap.newKeySet();
    final AtomicReference<Thread> first = new AtomicReference<>();
    volatile boolean interrupted;
    volatile int latePrice;

    DelayedCatalog(Mode mode) {
        this.mode = mode;
    }

    @Override
    public Quote invoke(Query query) {
        assertThat(Thread.currentThread().isVirtual()).isTrue();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(attempts.add(query.context().attemptId())).isTrue();
        if (!query.merchant().equals("A")) {
            var quote = new Quote(query, 46200);
            others.countDown();
            return quote;
        }
        if (first.compareAndSet(null, Thread.currentThread())) {
            entered.countDown();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
            while (true) {
                try {
                    if (!release.await(until - System.nanoTime(), TimeUnit.NANOSECONDS))
                        throw new AssertionError("Catalog not released");
                    // Simulate service time only after the observer releases the tool.
                    if (mode == Mode.DELAY) TimeUnit.MILLISECONDS.sleep(350);
                    break;
                } catch (InterruptedException cancelled) {
                    interrupted = true;
                    if (mode != Mode.LATE) throw new CancellationException();
                }
            }
            if (mode == Mode.LATE) {
                latePrice = 123;
                return new Quote(query, latePrice);
            }
        }
        return new Quote(query, 45000);
    }

    void awaitSearch() throws InterruptedException {
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(others.await(2, TimeUnit.SECONDS)).isTrue();
    }

    void releaseAndJoin() throws InterruptedException {
        release.countDown();
        if (first.get() != null)
            assertThat(first.get().join(java.time.Duration.ofSeconds(3))).isTrue();
    }

    @Override
    public void close() throws InterruptedException {
        releaseAndJoin();
    }
}
