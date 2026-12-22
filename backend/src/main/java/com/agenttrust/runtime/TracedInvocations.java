package com.agenttrust.runtime;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.concurrent.*;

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

    private record Job<Q, R>(Q query, Future<Completed<R>> future, long deadline) {}

    public record Answer<Q, R>(Q query, R result, String error) {}

    /** One-use authority. No writer, transaction, or mutable task state travels with the batch. */
    public static final class Batch<Q extends QueryTool.Input> {
        private final List<Q> queries;
        private final long deadline;
        private final java.util.concurrent.atomic.AtomicBoolean used = new java.util.concurrent.atomic.AtomicBoolean();

        private Batch(List<Q> queries, long deadline) {
            this.queries = queries;
            this.deadline = deadline;
        }
    }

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

    /** Runs every call concurrently with one deadline each and returns their outcomes in call order. */
    public <Q extends QueryTool.Input, R> List<Evidence> parallel(
            List<Call<Q>> calls, QueryTool<Q, R> tool, ResultRecorder<Q, R> recorder) {
        // The original synchronous API retains per-call deadlines and immediate ordered recording.
        var ordered = List.copyOf(calls);
        var recorded = new ArrayList<Evidence>();
        dispatch(prepare(ordered), tool, telemetry, timeoutMillis, answer -> {
            var start = ordered.get(recorded.size()).start();
            recorded.add(
                    answer.error() == null
                            ? recorder.record(start, answer.query(), answer.result())
                            : failure(start, answer.error(), TRUSTED_PLATFORM));
        });
        return List.copyOf(recorded);
    }

    public <Q extends QueryTool.Input> Batch<Q> prepare(List<Call<Q>> calls) {
        for (var call : calls) {
            var q = call.query();
            writer.claimTool(call.start(), q.context(), q.tool(), q.arguments());
        }
        return new Batch<>(
                calls.stream().map(Call::query).toList(),
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
    }

    public static <Q extends QueryTool.Input, R> List<Answer<Q, R>> invokeBatch(
            Batch<Q> batch, QueryTool<Q, R> tool, Telemetry telemetry) {
        var answers = new ArrayList<Answer<Q, R>>();
        dispatch(batch, tool, telemetry, 0, answers::add);
        return List.copyOf(answers);
    }

    private static <Q extends QueryTool.Input, R> void dispatch(
            Batch<Q> batch,
            QueryTool<Q, R> tool,
            Telemetry telemetry,
            long perCallMillis,
            java.util.function.Consumer<Answer<Q, R>> receive) {
        if (!batch.used.compareAndSet(false, true)) throw new IllegalStateException("Consumed batch");
        var jobs = new ArrayList<Job<Q, R>>();
        var pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (var query : batch.queries) {
                long deadline = perCallMillis == 0
                        ? batch.deadline
                        : System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(perCallMillis);
                var future = pool.submit(telemetry.tool(query.tool(), () -> {
                    if (perCallMillis == 0 && System.nanoTime() - deadline > 0) throw new QueryTool.TimedOut();
                    return new Completed<>(tool.invoke(query), System.nanoTime());
                }));
                jobs.add(new Job<>(query, future, deadline));
            }
            for (var job : jobs) receive.accept(collect(job));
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

    private static <Q, R> Answer<Q, R> collect(Job<Q, R> job) throws InterruptedException {
        var query = job.query();
        try {
            var done = job.future().get(job.deadline() - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (done.finished() - job.deadline() > 0) return new Answer<>(query, null, "TIMEOUT");
            return new Answer<>(query, done.result(), done.result() == null ? "INVALID_TOOL_RESULT" : null);
        } catch (TimeoutException timeout) {
            job.future().cancel(true);
            return new Answer<>(query, null, "TIMEOUT");
        } catch (ExecutionException error) {
            if (error.getCause() instanceof Error fatal) throw fatal;
            return new Answer<>(
                    query, null, error.getCause() instanceof QueryTool.TimedOut ? "TIMEOUT" : "TOOL_EXCEPTION");
        }
    }
}
