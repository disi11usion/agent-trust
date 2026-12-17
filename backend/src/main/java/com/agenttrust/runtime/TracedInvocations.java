package com.agenttrust.runtime;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.evidence.EvidenceRecorder.Ref;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/**
 * Runs agent tool calls in parallel and records their outcomes as evidence.
 *
 * <p>Tools run on virtual threads and only see their immutable query. Only the orchestration thread touches the
 * transaction-local writer: it records timeouts, tool exceptions and invalid results itself, and hands valid
 * results to a domain recorder.
 */
public final class TracedInvocations {
    /** A call whose ACCEPT (or RETRY) event is already recorded, with the query the tool will receive. */
    public record Call<Q>(Evidence start, Q query) {}

    /** Validates a non-null tool result and records it. Runs on the orchestration thread. */
    @FunctionalInterface
    public interface ResultRecorder<Q, R> {
        Evidence record(Evidence start, Q query, R result);
    }

    private record Completed<R>(R result, long finished) {}

    private record Job<Q, R>(Call<Q> call, Future<Completed<R>> future, long deadline) {}

    private final EvidenceRecorder writer;
    private final Telemetry telemetry;
    private final long timeoutMillis;

    public TracedInvocations(EvidenceRecorder writer, Telemetry telemetry, long timeoutMillis) {
        this.writer = writer;
        this.telemetry = telemetry;
        this.timeoutMillis = timeoutMillis;
    }

    public EvidenceRecorder writer() {
        return writer;
    }

    public Telemetry telemetry() {
        return telemetry;
    }

    public Evidence failure(Evidence start, String code, Source source) {
        return writer.step(FAILURE, start, Map.of("error", code), source);
    }

    /** Records a timeout of {@code start} followed by a retry; returns the RETRY event to call again from. */
    public Evidence timeoutAndRetry(Evidence start) {
        var timeout = failure(start, "TIMEOUT", TRUSTED_PLATFORM);
        return writer.step(
                RETRY,
                timeout,
                Map.of("call", start.id().toString()),
                Map.of(),
                TRUSTED_PLATFORM,
                new Ref(Relation.RETRY_OF, timeout));
    }

    /** Runs every call concurrently with one deadline each and returns their outcomes in call order. */
    public <Q, R> List<Evidence> parallel(List<Call<Q>> calls, Function<Q, R> tool, ResultRecorder<Q, R> recorder) {
        var jobs = new ArrayList<Job<Q, R>>();
        var pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (var call : calls) {
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
                var future =
                        pool.submit(telemetry.tool(() -> new Completed<>(tool.apply(call.query()), System.nanoTime())));
                jobs.add(new Job<>(call, future, deadline));
            }
            var results = new ArrayList<Evidence>();
            for (var job : jobs) results.add(collect(job, recorder));
            return List.copyOf(results);
        } catch (InterruptedException interrupted) {
            // Propagate cancellation. Re-interrupting here closes the virtual thread's JDBC socket during rollback.
            var cancelled = new CancellationException("Search interrupted");
            cancelled.initCause(interrupted);
            throw cancelled;
        } finally {
            // A non-cooperative tool cannot hold the task lock through ExecutorService.close().
            pool.shutdownNow();
        }
    }

    private <Q, R> Evidence collect(Job<Q, R> job, ResultRecorder<Q, R> recorder) throws InterruptedException {
        var start = job.call().start();
        R result;
        try {
            var completed = job.future().get(job.deadline() - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (completed.finished() - job.deadline() > 0) return failure(start, "TIMEOUT", TRUSTED_PLATFORM);
            result = completed.result();
        } catch (TimeoutException timeout) {
            job.future().cancel(true);
            return failure(start, "TIMEOUT", TRUSTED_PLATFORM);
        } catch (ExecutionException error) {
            if (error.getCause() instanceof Error fatal) throw fatal;
            return failure(start, "TOOL_EXCEPTION", TRUSTED_PLATFORM);
        }
        if (result == null) return failure(start, "INVALID_TOOL_RESULT", TRUSTED_PLATFORM);
        return recorder.record(start, job.call().query(), result);
    }
}
