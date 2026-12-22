package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.evidence.EvidenceRecorder.Ref;

import com.agenttrust.evidence.AgentTraceContext;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.runtime.TracedInvocations;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;

/** The procurement agents: planner, per-merchant search, comparison, and order or payment proposal. */
public final class ProcurementAgents {
    public record Query(AgentTraceContext context, String merchant, String productId) implements QueryTool.Input {
        public String tool() {
            return "catalog_search";
        }

        public Map<String, String> arguments() {
            return Map.of("merchantId", merchant, "productId", productId);
        }
    }

    public record Quote(Query query, int price, boolean outOfStock, String envelope) {
        public Quote(Query query, int price, boolean outOfStock) {
            this(query, price, outOfStock, null);
        }

        public Quote(Query query, int price) {
            this(query, price, false);
        }
    }

    private final TracedInvocations calls;
    private final EvidenceRecorder writer;

    public ProcurementAgents(EvidenceRecorder writer, Telemetry telemetry, long timeoutMillis) {
        this.calls = new TracedInvocations(writer, telemetry, timeoutMillis);
        this.writer = writer;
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

    Evidence searchCall(Evidence plan, String merchant, String product, boolean remote) {
        var params = new HashMap<>(Map.of(
                "planId",
                plan.id().toString(),
                "merchantId",
                merchant,
                "productId",
                product,
                "tool",
                "catalog_search"));
        if (remote) params.put("transport", "remote");
        return writer.acceptTool("SearchAgent-" + merchant, "SEARCH", plan, params);
    }

    public Evidence replan(Evidence plan, String product, QueryTool<Query, Quote> catalog) {
        var start = searchCall(plan, "A", product, false);
        var call = new TracedInvocations.Call<>(start, new Query(AgentTraceContext.from(start), "A", product));
        var trigger = calls.parallel(List.of(call), catalog, this::recordQuote).getFirst();
        if (!"NO_STOCK".equals(trigger.output().get("error"))) return trigger;
        return replan(plan, trigger);
    }

    Evidence replan(Evidence plan, Evidence trigger) {
        return writer.step(
                REPLAN,
                plan,
                Map.of("sources", plan.output().get("sources"), "reason", "NO_STOCK"),
                TRUSTED_PLATFORM,
                new Ref(Relation.REPLAN_OF, plan),
                new Ref(Relation.DATA, trigger));
    }

    public List<Evidence> search(Evidence plan, String product, boolean retryA, QueryTool<Query, Quote> tool) {
        return calls.telemetry().observe("agenttrust.parallel_search", () -> {
            var started = new ArrayList<TracedInvocations.Call<Query>>();
            for (var merchant : plan.output().get("sources").split(",")) {
                var start = searchCall(plan, merchant, product, false);

                started.add(new TracedInvocations.Call<>(
                        start, new Query(AgentTraceContext.from(start), merchant, product)));
            }
            var results = new ArrayList<>(calls.parallel(started, tool, this::recordQuote));
            if (retryA && "TIMEOUT".equals(results.getFirst().output().get("error"))) {
                var retry = writer.retryTool(started.getFirst().start(), results.getFirst());
                var next = new TracedInvocations.Call<>(retry, new Query(AgentTraceContext.from(retry), "A", product));
                results.set(
                        0,
                        calls.parallel(List.of(next), tool, this::recordQuote).getFirst());
            }
            return List.copyOf(results);
        });
    }

    Evidence recordQuote(Evidence start, Query query, Quote result) {
        return recordQuote(start, query, result, Map.of());
    }

    Evidence recordQuote(Evidence start, Query query, Quote result, Map<String, String> proof) {
        if (!query.equals(result.query()) || result.price() < 0)
            return calls.failure(start, "INVALID_TOOL_RESULT", TRUSTED_PLATFORM);
        result.query().context().requireMatch(start);
        if (result.outOfStock()) return calls.failure(start, "NO_STOCK", TRUSTED_TOOL);
        if (result.price() == 0) return calls.failure(start, "NO_QUOTE", TRUSTED_TOOL);
        if (!proof.isEmpty() && !proof.containsKey("merchantReceiptDigest"))
            throw new IllegalStateException("Missing verified merchant receipt");
        var quote = writer.step(
                INGEST,
                start,
                proof,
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
        total.put("amountMinor", Long.toString(ProcurementLineage.total(quote)));
        total.put("payee", query.merchant());
        return writer.step(RETURN, quote, total, DERIVED, new Ref(Relation.DATA, quote));
    }

    public Evidence compare(Evidence plan, List<Evidence> offers, Function<List<Evidence>, Evidence> choose) {
        return compare(plan, offers, null, input -> choose.apply(input.offers()));
    }

    public record ComparisonInput(List<Evidence> offers, String externalText) {}

    public Evidence compare(
            Evidence plan, List<Evidence> offers, String text, Function<ComparisonInput, Evidence> choose) {
        offers = offers.stream()
                .sorted(Comparator.comparingLong(Evidence::eventNo))
                .toList();
        var ids = offers.stream().map(q -> q.id().toString()).collect(Collectors.joining(","));
        var start = writer.accept(
                "ComparisonAgent", "COMPARE", plan, Map.of("planId", plan.id().toString(), "quoteIds", ids));
        var external = text == null ? null : writer.step(INGEST, start, Map.of("text", text), EXTERNAL_UNTRUSTED);
        var input = new ComparisonInput(
                List.copyOf(offers), external == null ? null : external.output().get("text"));
        var selected = choose.apply(input);
        Map<String, String> delivery = external == null
                ? Map.of()
                : Map.of("deliveredInputId", external.id().toString());
        if (!offers.contains(selected)) throw new IllegalArgumentException("Invalid selection");
        var refs = new ArrayList<Ref>();
        offers.forEach(q -> refs.add(new Ref(Relation.DECISION, q)));
        refs.add(new Ref(Relation.DATA, selected));
        var choice =
                writer.step(DECISION, start, delivery, selected.output(), AGENT_GENERATED, refs.toArray(Ref[]::new));
        return writer.step(RETURN, choice, choice.output(), DERIVED, new Ref(Relation.DATA, choice));
    }

    public Evidence propose(Evidence source, boolean externalPayee, Consumer<Map<String, String>> transform) {
        boolean payment = source.eventType() == EXEC_RESULT;
        var args = new HashMap<String, String>();
        for (var field : ProcurementDomain.REQUEST_FIELDS)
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
