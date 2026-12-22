package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.TRUSTED_PLATFORM;
import static com.agenttrust.procurement.ProcurementAgents.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.demo.*;
import com.agenttrust.runtime.*;
import com.agenttrust.runtime.TracedInvocations.*;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.*;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Component;

/** Derive the next action solely from verified plan, signed scenario and ordered search attempts. */
@Component
record SearchRound(
        DispatchRepository dispatches,
        ProcurementRoles roles,
        PaymentProposal payments,
        SearchTransport transport,
        TaskWorkflow workflow,
        TaskRepository tasks,
        CriticalGateway gateway,
        Telemetry telemetry) {
    private static final long TIMEOUT_MS = 2000;

    sealed interface Step {}

    record Waiting() implements Step {}

    record Revoked() implements Step {}

    record Done(CriticalGateway.Outcome outcome) implements Step {}

    record Remote(com.agenttrust.remote.RoleCalls.Job job) implements Step {}

    record Search(SearchTransport.Work work) implements Step {}

    boolean remote(List<Evidence> starts) {
        return transport.remote(starts);
    }

    Search lookup(List<Evidence> starts) {
        return new Search(
                transport.lookup(starts.stream().map(SearchRound::query).toList()));
    }

    Step start(TaskWorkflow.Confirmed confirmed, Scenario scenario, UUID owner) {
        var writer = confirmed.writer();
        tasks.transition(confirmed.task(), TaskStatus.AUTHORIZED);
        if (transport.enabled()) return roles.plan(writer, owner, confirmed.authorization(), scenario);
        var plan = new ProcurementAgents(writer, telemetry, TIMEOUT_MS).plan(confirmed.authorization());
        return initial(writer, plan, scenario == Scenario.OUT_OF_STOCK, owner, confirmed.authorization(), scenario);
    }

    private Search initial(
            EvidenceRecorder writer, Evidence plan, boolean probe, UUID owner, Evidence grant, Scenario scenario) {
        var agents = new ProcurementAgents(writer, telemetry, TIMEOUT_MS);
        var merchants =
                probe ? List.of("A") : List.of(plan.output().get("sources").split(","));
        var starts = merchants.stream()
                .map(m -> agents.searchCall(plan, m, grant.output().get("productId"), transport.enabled()))
                .toList();
        return publish(writer, starts, owner, probe, scenario);
    }

    private Search publish(
            EvidenceRecorder writer, List<Evidence> starts, UUID owner, boolean probe, Scenario scenario) {
        var calls = starts.stream().map(e -> new Call<>(e, query(e))).toList();
        var batch = new TracedInvocations(writer, telemetry, TIMEOUT_MS).prepare(calls);
        var deadline = dispatches.publish(starts.getFirst().taskId(), owner, starts, TIMEOUT_MS);
        return new Search(transport.prepare(batch, starts, deadline, scenario, probe));
    }

    private static Query query(Evidence start) {
        return new Query(
                AgentTraceContext.from(start),
                start.input().get("merchantId"),
                start.input().get("productId"));
    }

    Step advance(
            Task task,
            Scenario scenario,
            UUID owner,
            EvidenceRecorder writer,
            List<Evidence> events,
            List<Evidence> starts,
            List<Answer<Query, Quote>> answers) {
        var agents = new ProcurementAgents(writer, telemetry, TIMEOUT_MS);
        var plan = events.stream()
                .filter(e -> e.eventType() == REPLAN || e.eventType() == DECISION && "PLAN".equals(e.action()))
                .toList()
                .getLast();
        boolean probe = scenario == Scenario.OUT_OF_STOCK && plan.eventType() != REPLAN;
        boolean lost = answers == null;
        require(lost || answers.size() == starts.size());
        var observations = transport.observations(starts, answers, scenario, probe);
        var results = new ArrayList<Evidence>();
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            require(plan.id().toString().equals(start.input().get("planId")));
            var query = query(start);
            var answer = lost ? new Answer<Query, Quote>(query, null, "RESULT_UNKNOWN") : answers.get(i);
            require(query.equals(answer.query()));
            var observed = observations.get(start.attemptId());
            var result = observed != null
                    ? transport.record(observed, start, query, writer, agents)
                    : answer.error() == null
                            ? agents.recordQuote(start, query, answer.result())
                            : writer.step(FAILURE, start, Map.of("error", answer.error()), TRUSTED_PLATFORM);
            dispatches.finish(start, result, writer);
            results.add(result);
        }
        // The entire batch is terminal before admitting retries. A RETRY can never start another retry.
        for (int i = 0; i < starts.size(); i++)
            if (starts.get(i).eventType() == RETRY
                    && "RESULT_UNKNOWN".equals(results.get(i).output().get("error")))
                return new Done(workflow.failed(task, results.get(i)));
        var retries = new ArrayList<Evidence>();
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            var result = results.get(i);
            if (start.eventType() == ACCEPT
                    && ("RESULT_UNKNOWN".equals(result.output().get("error"))
                            || scenario == Scenario.RETRY_A
                                    && "SearchAgent-A".equals(start.agentId())
                                    && "TIMEOUT".equals(result.output().get("error"))))
                retries.add(writer.retryTool(start, result));
        }
        if (!retries.isEmpty()) return publish(writer, retries, owner, probe, scenario);
        if (probe) {
            var trigger = results.getFirst();
            if (!"NO_STOCK".equals(trigger.output().get("error"))) return new Done(workflow.failed(task, trigger));
            return initial(
                    writer,
                    agents.replan(plan, trigger),
                    false,
                    owner,
                    events.stream()
                            .filter(e -> e.eventType() == AUTHORIZE)
                            .toList()
                            .getLast(),
                    scenario);
        }
        // A previous round may have recorded B and C while A timed out.
        var offers = new ArrayList<Evidence>();
        for (var e : events)
            if (e.eventNo() > plan.eventNo() && e.eventType() == RETURN && "SEARCH".equals(e.action())) offers.add(e);
        offers.addAll(results);
        if (transport.enabled()
                && offers.stream()
                        .anyMatch(e -> e.eventType() == RETURN
                                && (scenario != Scenario.OMIT_B
                                        || !"B".equals(e.output().get("merchantId")))))
            return roles.compare(writer, owner, plan, scenario, offers, false);
        var comparison = new ScenarioRuntime(agents, null).compare(plan, scenario, offers);
        return finish(task, scenario, owner, writer, agents, comparison);
    }

    Step resume(
            Task task,
            Scenario scenario,
            UUID owner,
            EvidenceRecorder writer,
            List<Evidence> events,
            Evidence start,
            com.agenttrust.remote.RoleCalls.Reply reply) {
        var result = roles.receive(writer, events, start, reply);
        if (start.action().equals("PAY")) return payments.complete(task, events, result);
        if (result.eventType() == DECISION)
            return initial(
                    writer,
                    result,
                    scenario == Scenario.OUT_OF_STOCK,
                    owner,
                    events.stream()
                            .filter(e -> e.eventType() == AUTHORIZE)
                            .toList()
                            .getLast(),
                    scenario);
        if (result.eventType() == RETURN && "SIDE_EXPOSURE".equals(start.input().get("roleFixture")))
            return roles.compareAgain(writer, owner, events, start);
        return finish(task, scenario, owner, writer, new ProcurementAgents(writer, telemetry, TIMEOUT_MS), result);
    }

    private Step finish(
            Task task,
            Scenario scenario,
            UUID owner,
            EvidenceRecorder writer,
            ProcurementAgents agents,
            Evidence result) {
        if (result.eventType() == FAILURE) return new Done(workflow.failed(task, result));
        if (result.eventType() == EXEC_REQ) return payments.order(task, result, owner, scenario);
        if (PurchaseIntent.parse(task.originalRequest()).type() != PurchaseIntent.Type.SEARCH_PRODUCT
                || scenario == Scenario.ATTEMPT_ORDER) {
            if (transport.enabled()) return roles.order(writer, owner, result, scenario);
            var request = agents.propose(result, false, _ -> {});
            return new Done(gateway.enter(task, request.id(), scenario.name()));
        }
        if (scenario == Scenario.ATTEMPT_PAY) {
            try {
                writer.accept("PaymentAgent", "PAY", result, result.output());
                throw new IllegalStateException("Unexpected payment acceptance");
            } catch (RejectedAttempt.Denied denied) {
                if (!"ACTION_OUTSIDE_AUTHORIZATION".equals(denied.getMessage())) throw denied;
            }
        }
        tasks.transition(task, TaskStatus.COMPLETED);
        return new Done(new CriticalGateway.Outcome(task.id(), result.id(), null, null, null, false));
    }
}
