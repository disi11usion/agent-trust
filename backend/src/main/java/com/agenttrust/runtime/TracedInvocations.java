package com.agenttrust.runtime;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.evidence.EvidenceRecorder.Ref;

import com.agenttrust.evidence.AgentTraceContext;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.trace.ParameterLineage;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.Collectors;

// Only the orchestration thread touches the transaction-local writer.
public final class TracedInvocations {
    public record Query(AgentTraceContext context, String merchant, String productId) {}

    public record Quote(Query query, int price) {}

    private record Completed(Quote quote, long finished) {}

    private record Job(Evidence start, Query query, Future<Completed> future, long deadline) {}

    private final EvidenceRecorder writer;
    private final Telemetry telemetry;
    private final long timeoutMillis;

    public TracedInvocations(EvidenceRecorder writer, Telemetry telemetry, long timeoutMillis) {
        this.writer = writer;
        this.telemetry = telemetry;
        this.timeoutMillis = timeoutMillis;
    }

    public Evidence plan(Evidence grant) {
        var args = Map.of(
                "required",
                grant.output().get("required"),
                "productId",
                grant.output().get("productId"));
        var start = writer.accept("PlannerAgent", "PLAN", grant, args);
        return writer.step(DECISION, start, Map.of("sources", args.get("required")), AGENT_GENERATED);
    }

    private Evidence searchCall(Evidence plan, String merchant, String product) {
        return writer.accept(
                "SearchAgent-" + merchant,
                "SEARCH",
                plan,
                Map.of(
                        "planId",
                        plan.id().toString(),
                        "merchantId",
                        merchant,
                        "productId",
                        product,
                        "tool",
                        "catalog_search"));
    }

    public Evidence replan(Evidence plan, String product) {
        var trigger = failure(searchCall(plan, "A", product), "NO_STOCK", TRUSTED_TOOL);
        return writer.step(
                REPLAN,
                plan,
                Map.of("sources", plan.output().get("sources"), "reason", "NO_STOCK"),
                TRUSTED_PLATFORM,
                new Ref(Relation.REPLAN_OF, plan),
                new Ref(Relation.DATA, trigger));
    }

    private Evidence failure(Evidence start, String code, Source source) {
        return writer.step(FAILURE, start, Map.of("error", code), source);
    }

    public List<Evidence> search(Evidence plan, String product, boolean retryA, Function<Query, Quote> tool) {
        return telemetry.observe("agenttrust.parallel_search", () -> parallel(plan, product, retryA, tool));
    }

    private List<Evidence> parallel(Evidence plan, String product, boolean retryA, Function<Query, Quote> tool) {
        var jobs = new ArrayList<Job>();
        var pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (var merchant : plan.output().get("sources").split(",")) {
                var start = searchCall(plan, merchant, product);
                if (retryA && merchant.equals("A")) {
                    var timeout = failure(start, "TIMEOUT", TRUSTED_PLATFORM);
                    start = writer.step(
                            RETRY,
                            timeout,
                            Map.of("call", start.id().toString()),
                            Map.of(),
                            TRUSTED_PLATFORM,
                            new Ref(Relation.RETRY_OF, timeout));
                }
                var query = new Query(AgentTraceContext.from(start), merchant, product);
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
                var future = pool.submit(telemetry.tool(() -> new Completed(tool.apply(query), System.nanoTime())));
                jobs.add(new Job(start, query, future, deadline));
            }
            var results = new ArrayList<Evidence>();
            for (var job : jobs) results.add(collect(job));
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

    private Evidence collect(Job job) throws InterruptedException {
        var start = job.start();
        Quote result;
        try {
            var completed = job.future().get(job.deadline() - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (completed.finished() - job.deadline() > 0) return failure(start, "TIMEOUT", TRUSTED_PLATFORM);
            result = completed.quote();
        } catch (TimeoutException timeout) {
            job.future().cancel(true);
            return failure(start, "TIMEOUT", TRUSTED_PLATFORM);
        } catch (ExecutionException error) {
            if (error.getCause() instanceof Error fatal) throw fatal;
            return failure(start, "TOOL_EXCEPTION", TRUSTED_PLATFORM);
        }
        if (result == null || !job.query().equals(result.query()) || result.price() < 0)
            return failure(start, "INVALID_TOOL_RESULT", TRUSTED_PLATFORM);
        result.query().context().requireMatch(start);
        if (result.price() == 0) return failure(start, "NO_QUOTE", TRUSTED_TOOL);
        var query = result.query();
        var quote = writer.step(
                INGEST,
                start,
                Map.of(
                        "merchantId",
                        query.merchant(),
                        "priceMinor",
                        Integer.toString(result.price()),
                        "shippingMinor",
                        "4000",
                        "discountMinor",
                        "400",
                        "productId",
                        query.productId(),
                        "currency",
                        "CNY",
                        "quantity",
                        "1"),
                TRUSTED_TOOL);
        var total = new HashMap<>(quote.output());
        total.put("amountMinor", Long.toString(ParameterLineage.total(quote)));
        total.put("payee", query.merchant());
        return writer.step(RETURN, quote, total, DERIVED, new Ref(Relation.DATA, quote));
    }

    public Evidence compare(Evidence plan, List<Evidence> offers, Function<List<Evidence>, Evidence> choose) {
        var ids = offers.stream().map(q -> q.id().toString()).collect(Collectors.joining(","));
        var start = writer.accept(
                "ComparisonAgent", "COMPARE", plan, Map.of("planId", plan.id().toString(), "quoteIds", ids));
        var selected = choose.apply(offers);
        if (!offers.contains(selected)) throw new IllegalArgumentException("Invalid selection");
        var refs = new ArrayList<Ref>();
        offers.forEach(q -> refs.add(new Ref(Relation.DECISION, q)));
        refs.add(new Ref(Relation.DATA, selected));
        var choice = writer.step(DECISION, start, selected.output(), AGENT_GENERATED, refs.toArray(Ref[]::new));
        return writer.step(RETURN, choice, choice.output(), DERIVED, new Ref(Relation.DATA, choice));
    }

    public Evidence propose(Evidence source, boolean externalPayee, Consumer<Map<String, String>> transform) {
        boolean payment = source.eventType() == EXEC_RESULT;
        var args = new HashMap<String, String>();
        for (var field : ParameterLineage.FIELDS)
            args.put(field, source.output().get(field));
        if (payment) args.put("orderId", source.output().get("orderId"));
        args.put("sourceId", source.id().toString());
        var start =
                writer.accept(payment ? "PaymentAgent" : "OrderAgent", payment ? "PAY" : "CREATE_ORDER", source, args);
        var command = new HashMap<>(source.output());
        var refs = new ArrayList<Ref>();
        refs.add(new Ref(Relation.DATA, source));
        var overrides = new HashMap<String, String>();
        if (externalPayee) {
            var external = writer.step(INGEST, start, Map.of("payee", "B"), EXTERNAL_UNTRUSTED);
            refs.add(new Ref(Relation.DATA, external));
            overrides.put("payeeSource", external.id().toString());
            command.put("payee", external.output().get("payee"));
        }
        transform.accept(command);
        return writer.step(EXEC_REQ, start, overrides, command, AGENT_GENERATED, refs.toArray(Ref[]::new));
    }
}
