package com.agenttrust.procurement;

import static com.agenttrust.procurement.ProcurementAgents.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.*;
import com.agenttrust.remote.*;
import com.agenttrust.runtime.*;
import com.agenttrust.runtime.TracedInvocations.*;
import com.agenttrust.shared.Telemetry;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Component;

@Component
record SearchTransport(AgentProofs proofs, AgentTransport http, Telemetry telemetry) {
    interface Work {
        List<Answer<Query, Quote>> collect(QueryTool<Query, Quote> custom);
    }

    boolean enabled() {
        return proofs.keys().remote;
    }

    boolean remote(List<Evidence> starts) {
        require(starts.stream().allMatch(e -> Ticket.remote(e) == enabled()));
        return enabled();
    }

    private static void requireNoTransaction() {
        require(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
    }

    Work prepare(Batch<Query> batch, List<Evidence> starts, OffsetDateTime deadline, Scenario scenario, boolean probe) {
        boolean retry = starts.getFirst().eventType() == Evidence.Kind.RETRY;
        QueryTool<Query, Quote> selected = remote(starts)
                ? new RemoteCatalog(
                        http,
                        proofs.issue(
                                starts,
                                scenario.name(),
                                probe,
                                deadline.toInstant().toEpochMilli()))
                : ScenarioRuntime.catalog(scenario, probe, retry);
        var tracing = telemetry;
        boolean local = !enabled();
        return custom -> {
            if (!local) requireNoTransaction();
            return tracing.observe(
                    "agenttrust.parallel_search",
                    () -> TracedInvocations.invokeBatch(
                            batch, local && !probe && custom != null ? custom : selected, tracing));
        };
    }

    // Takeover may only read the original attempt. A new POST requires a fresh signed RETRY.
    Work lookup(List<Query> queries) {
        var client = http;
        return ignored -> {
            requireNoTransaction();
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var jobs = queries.stream()
                        .map(query -> CompletableFuture.supplyAsync(
                                () -> {
                                    var ctx = query.context();
                                    var raw = client.request(ctx.agentId(), ctx.attemptId(), null);
                                    return new Answer<>(
                                            query,
                                            new Quote(
                                                    query,
                                                    0,
                                                    false,
                                                    raw == null
                                                            ? null
                                                            : Base64.getEncoder()
                                                                    .encodeToString(raw)),
                                            null);
                                },
                                executor))
                        .toList();
                return jobs.stream().map(CompletableFuture::join).toList();
            }
        };
    }

    Map<UUID, AgentProofs.Observation> observations(
            List<Evidence> starts, List<Answer<Query, Quote>> answers, Scenario scenario, boolean probe) {
        if (!remote(starts)) return Map.of();
        require(answers != null);
        var raw = new HashMap<UUID, byte[]>();
        for (var answer : answers) {
            if (answer.result() != null && answer.result().envelope() != null)
                raw.put(
                        answer.query().context().attemptId(),
                        Base64.getDecoder().decode(answer.result().envelope()));
        }
        return proofs.receive(starts, raw, scenario.name(), probe);
    }

    Evidence record(
            AgentProofs.Observation observation,
            Evidence start,
            Query query,
            EvidenceRecorder writer,
            ProcurementAgents agents) {
        if (observation.error() != null)
            return writer.step(
                    Evidence.Kind.FAILURE,
                    start,
                    observation.proof(),
                    Map.of("error", observation.error()),
                    Evidence.Source.TRUSTED_PLATFORM);
        return agents.recordQuote(start, query, new Quote(query, observation.price()), observation.proof());
    }
}
