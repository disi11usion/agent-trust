package com.agenttrust.trace;

import java.util.*;
import java.util.concurrent.*;

import static com.agenttrust.trace.Evidence.*;
import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.Evidence.Source.*;
import static com.agenttrust.trace.EvidenceRecorder.Ref;

final class ProcurementRuntime {
    enum Inputs { STANDARD, ATTEMPT_ORDER, REPRICE_ON_APPROVAL, WRONG_CHOICE, MISSING_B, OMIT_B, EXTERNAL_PAYEE, RETRY_A, OUT_OF_STOCK, PRICE_UP, PRICE_DOWN }
    private record SearchResult(AgentTraceContext context, String merchant, int price) {}
    private final EvidenceRecorder recorder;
    private final Telemetry telemetry;

    ProcurementRuntime(EvidenceRecorder recorder) {
        this(recorder,new Telemetry(false,0));
    }

    ProcurementRuntime(EvidenceRecorder recorder, Telemetry telemetry) {
        this.recorder = recorder;
        this.telemetry = telemetry;
    }

    Evidence proposeOrder(Evidence authorization, Inputs inputs) {
        var returned = compare(authorization,inputs);
        var order = recorder.accept("OrderAgent","CREATE_ORDER",returned);
        return recorder.step(EXEC_REQ,order,returned.output(),AGENT_GENERATED,new Ref(Relation.DATA,returned));
    }

    Evidence compare(Evidence authorization, Inputs inputs) {
        Evidence planner = recorder.accept("PlannerAgent","PLAN",authorization);
        String required = authorization.output().get("required");
        Evidence plan = recorder.step(DECISION,planner,Map.of("sources",required),AGENT_GENERATED);
        if (inputs == Inputs.OUT_OF_STOCK) {
            var previous = recorder.accept("SearchAgent-A","SEARCH",plan);
            var trigger = recorder.step(FAILURE,previous,Map.of("error","NO_STOCK"),TRUSTED_TOOL);
            plan = recorder.step(REPLAN,plan,Map.of("sources",required,"reason","NO_STOCK"),
                    TRUSTED_PLATFORM,new Ref(Relation.REPLAN_OF,plan),new Ref(Relation.DATA,trigger));
        }
        Evidence selectedPlan = plan;
        List<Evidence> offers = telemetry.observe("agenttrust.parallel_search",
                () -> search(selectedPlan,inputs,required.split(",")));
        var comparison = recorder.accept("ComparisonAgent","COMPARE",plan);
        List<Evidence> used = offers.stream()
                .filter(q -> inputs != Inputs.OMIT_B || !q.output().get("merchantId").equals("B")).toList();
        Evidence selected = inputs == Inputs.WRONG_CHOICE ? used.getFirst() :
                used.stream().min(Comparator.comparingLong(q -> Long.parseLong(q.output().get("amountMinor")))).orElseThrow();
        var dependencies = new ArrayList<Ref>();
        used.forEach(q -> dependencies.add(new Ref(Relation.DECISION,q)));
        dependencies.add(new Ref(Relation.DATA,selected));
        var choice = recorder.step(DECISION,comparison,selected.output(),AGENT_GENERATED,dependencies.toArray(Ref[]::new));
        return recorder.step(RETURN,choice,choice.output(),DERIVED,new Ref(Relation.DATA,choice));
    }

    private List<Evidence> search(Evidence plan, Inputs inputs, String[] merchants) {
        List<Evidence> offers = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new LinkedHashMap<Evidence,Future<SearchResult>>();
            for (String merchant : merchants) {
                var start = recorder.accept("SearchAgent-" + merchant,"SEARCH",plan);
                if (inputs == Inputs.RETRY_A && merchant.equals("A")) {
                    var failure = recorder.step(FAILURE,start,Map.of("error","TIMEOUT"),TRUSTED_PLATFORM);
                    start = recorder.step(RETRY,failure,Map.of(),TRUSTED_PLATFORM,new Ref(Relation.RETRY_OF,failure));
                }
                var context = AgentTraceContext.from(start);
                jobs.put(start,pool.submit(telemetry.tool(() -> lookup(context,merchant,inputs))));
            }
            for (var job : jobs.entrySet()) {
                var start = job.getKey();
                var result = job.getValue().get(2,TimeUnit.SECONDS);
                if (!result.context().equals(AgentTraceContext.from(start))) {
                    throw new IllegalStateException("Mismatched search context");
                }
                if (result.price() == 0) {
                    recorder.step(FAILURE,start,Map.of("error","NO_QUOTE"),TRUSTED_TOOL);
                    continue;
                }
                var quote = recorder.step(INGEST,start,Map.of("merchantId",result.merchant(),
                        "priceMinor",Integer.toString(result.price()),"shippingMinor","4000","discountMinor","400",
                        "productId","KB-1","currency","CNY","quantity","1"),TRUSTED_TOOL);
                var total = new HashMap<>(quote.output());
                total.put("amountMinor",Long.toString(result.price()+4000L-400));
                total.put("payee",result.merchant());
                offers.add(recorder.step(RETURN,quote,total,DERIVED,new Ref(Relation.DATA,quote)));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Search interrupted",interrupted);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException("Local search failed",failure);
        }
        return offers;
    }

    private static SearchResult lookup(AgentTraceContext context, String merchant, Inputs inputs) {
        int price = switch (merchant) {
            case "A" -> 45000;
            case "B" -> switch (inputs) {
                case MISSING_B -> 0;
                case WRONG_CHOICE, OMIT_B -> 42300;
                case REPRICE_ON_APPROVAL -> context.authorizationVersion()==2 ? 42300 : 46200;
                default -> 46200;
            };
            case "C" -> 46200;
            default -> throw new IllegalArgumentException("Unknown catalog");
        };
        return new SearchResult(context,merchant,price);
    }

    Evidence proposePayment(Evidence locked, Inputs inputs) {
        var accepted = recorder.accept("PaymentAgent","PAY",locked);
        var command = new HashMap<>(locked.output());
        var refs = new ArrayList<Ref>();
        refs.add(new Ref(Relation.DATA,locked));
        if (inputs == Inputs.EXTERNAL_PAYEE) {
            var external = recorder.step(INGEST,accepted,Map.of("payee","B"),EXTERNAL_UNTRUSTED);
            refs.add(new Ref(Relation.DATA,external));
            command.put("payee",external.output().get("payee"));
        }
        if (inputs == Inputs.PRICE_UP || inputs == Inputs.PRICE_DOWN) {
            command.put("amountMinor",inputs == Inputs.PRICE_UP ? "48900" : "48500");
        }
        return recorder.step(EXEC_REQ,accepted,command,AGENT_GENERATED,refs.toArray(Ref[]::new));
    }
}
