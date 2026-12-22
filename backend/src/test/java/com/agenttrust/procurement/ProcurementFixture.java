package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.TRUSTED_PLATFORM;
import static com.agenttrust.procurement.ProcurementAgents.*;
import static com.agenttrust.procurement.demo.Scenario.STANDARD;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.MockCatalog;
import com.agenttrust.runtime.*;
import com.agenttrust.runtime.TracedInvocations.Call;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.function.Function;

/** Constructs synthetic histories inside trace tests. Real confirmations use SearchRound. */
public record ProcurementFixture(EvidenceRecorder writer, Telemetry telemetry, long timeoutMillis) {
    public ProcurementFixture(EvidenceRecorder writer) {
        this(writer, new Telemetry(false, 0), 2000);
    }

    public Evidence plan(Evidence grant) {
        return new ProcurementAgents(writer).plan(grant);
    }

    public Evidence standardOrder(Evidence grant) {
        return standardOrder(grant, new MockCatalog(STANDARD, false, false));
    }

    public Evidence standardOrder(Evidence grant, QueryTool<Query, Quote> catalog) {
        var plan = plan(grant);
        var results = search(plan, grant.output().get("productId"), false, catalog);
        var used = results.stream().filter(e -> e.eventType() == RETURN).toList();
        var agents = new ProcurementAgents(writer);
        return agents.propose(agents.compare(plan, used, STANDARD), STANDARD);
    }

    public Evidence compare(Evidence plan, List<Evidence> offers, Function<List<Evidence>, Evidence> choose) {
        return new ProcurementAgents(writer).compare(plan, offers, false, input -> choose.apply(input.offers()));
    }

    public Evidence propose(Evidence chosen) {
        return new ProcurementAgents(writer).propose(chosen, STANDARD);
    }

    public List<Evidence> search(Evidence plan, String product, boolean retryA, QueryTool<Query, Quote> tool) {
        var agents = new ProcurementAgents(writer);
        var starts = Arrays.stream(plan.output().get("sources").split(","))
                .map(m -> agents.searchCall(plan, m, product, false))
                .toList();
        var results = collect(starts, tool, agents);
        if (retryA && "TIMEOUT".equals(results.getFirst().output().get("error"))) {
            var retry = writer.retryTool(starts.getFirst(), results.getFirst());
            results.set(0, collect(List.of(retry), tool, agents).getFirst());
        }
        return List.copyOf(results);
    }

    private List<Evidence> collect(List<Evidence> starts, QueryTool<Query, Quote> tool, ProcurementAgents agents) {
        var calls =
                starts.stream().map(s -> new Call<>(s, SearchRound.query(s))).toList();
        var batch = TracedInvocations.prepare(writer, calls, timeoutMillis);
        var results = new ArrayList<Evidence>();
        for (var answer : TracedInvocations.invokeBatch(batch, tool, telemetry)) {
            var start = starts.get(results.size());
            results.add(
                    answer.error() == null
                            ? agents.recordQuote(start, answer.query(), answer.result())
                            : writer.step(FAILURE, start, Map.of("error", answer.error()), TRUSTED_PLATFORM));
        }
        return results;
    }
}
