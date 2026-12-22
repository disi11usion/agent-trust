package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.remote.RoleCalls;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
record ProcurementRoles(RoleCalls roles, DispatchRepository dispatches, com.agenttrust.task.TaskRepository tasks) {
    SearchRound.Done queryOnly(
            EvidenceRecorder writer, com.agenttrust.task.Task task, Evidence result, Scenario scenario) {
        if (scenario == Scenario.ATTEMPT_PAY) {
            try {
                writer.accept("PaymentAgent", "PAY", result, result.output());
                throw new IllegalStateException("Unexpected payment acceptance");
            } catch (RejectedAttempt.Denied denied) {
                if (!"ACTION_OUTSIDE_AUTHORIZATION".equals(denied.getMessage())) throw denied;
            }
        }
        tasks.transition(task, com.agenttrust.task.TaskStatus.COMPLETED);
        return new SearchRound.Done(
                new com.agenttrust.gateway.CriticalGateway.Outcome(task.id(), result.id(), null, null, null, false));
    }

    SearchRound.Remote plan(EvidenceRecorder writer, UUID owner, Evidence grant, Scenario scenario) {
        var values = Map.of(
                "required",
                grant.output().get("required"),
                "productId",
                grant.output().get("productId"));
        var start = writer.accept(
                "PlannerAgent", "PLAN", grant, RoleCalls.arguments(values, List.of(values), scenario.name()));
        return new SearchRound.Remote(roles.issue(owner, start, List.of(values)));
    }

    SearchRound.Remote compare(
            EvidenceRecorder writer, UUID owner, Evidence plan, Scenario scenario, List<Evidence> used) {
        var values = used.stream()
                .map(e -> Map.of(
                        "id",
                        e.id().toString(),
                        "merchantId",
                        e.output().get("merchantId"),
                        "amountMinor",
                        e.output().get("amountMinor")))
                .toList();
        var args = RoleCalls.arguments(ProcurementAgents.comparisonArgs(plan, used), values, scenario.name());
        var start = writer.accept("ComparisonAgent", "COMPARE", plan, args);
        return new SearchRound.Remote(roles.issue(owner, start, values));
    }

    SearchRound.Remote compareAgain(EvidenceRecorder writer, UUID owner, List<Evidence> events, Evidence start) {
        var plan = events.stream()
                .filter(e -> e.id().toString().equals(start.input().get("planId")))
                .findFirst()
                .orElseThrow();
        return compare(writer, owner, plan, Scenario.STANDARD, offers(events, start));
    }

    private List<Evidence> offers(List<Evidence> events, Evidence start) {
        var ids = List.of(start.input().get("quoteIds").split(","));
        var used = events.stream()
                .filter(e -> ids.contains(e.id().toString())
                        && e.eventType() == RETURN
                        && "SEARCH".equals(e.action())
                        && e.authorizationId().equals(start.authorizationId()))
                .toList();
        require(used.size() == ids.size());
        return used;
    }

    SearchRound.Remote order(EvidenceRecorder writer, UUID owner, Evidence comparison, Scenario scenario) {
        var args = new HashMap<>(comparison.output());
        args.put("sourceId", comparison.id().toString());
        var values = List.of(comparison.output());
        var start = writer.accept(
                "OrderAgent", "CREATE_ORDER", comparison, RoleCalls.arguments(args, values, scenario.name()));
        return new SearchRound.Remote(roles.issue(owner, start, values));
    }

    private Evidence proposal(EvidenceRecorder writer, List<Evidence> events, Evidence start, RoleCalls.Result result) {
        var source = events.stream()
                .filter(e -> e.id().toString().equals(start.input().get("sourceId")))
                .findFirst()
                .orElseThrow();
        boolean pay = "PAY".equals(start.action());
        require(source.authorizationId().equals(start.authorizationId())
                && (pay
                        ? source.eventType() == EXEC_RESULT && source.action().equals("CREATE_ORDER")
                        : source.eventType() == RETURN && source.action().equals("COMPARE")));
        var agents = new ProcurementAgents(writer);
        var external =
                pay && "EXTERNAL_PAYEE".equals(start.input().get("roleFixture")) ? agents.externalPayee(start) : null;
        return agents.recordProposal(start, source, result.content(), result.proof(), external);
    }

    Evidence receive(EvidenceRecorder writer, List<Evidence> events, Evidence start, RoleCalls.Reply reply) {
        var result = roles.receive(start, reply);
        var terminal = result.error() != null
                ? writer.step(FAILURE, start, result.proof(), Map.of("error", result.error()), TRUSTED_PLATFORM)
                : switch (start.action()) {
                    case "PLAN" -> writer.step(DECISION, start, result.proof(), result.content(), AGENT_GENERATED);
                    case "CREATE_ORDER", "PAY" -> proposal(writer, events, start, result);
                    case "COMPARE" -> comparison(writer, events, start, result);
                    default -> throw new IllegalArgumentException("Unexpected role");
                };
        dispatches.finish(start, terminal, writer);
        return terminal;
    }

    private Evidence comparison(
            EvidenceRecorder writer, List<Evidence> events, Evidence start, RoleCalls.Result result) {
        var offers = offers(events, start);
        var choice = offers.stream()
                .filter(e -> e.id().toString().equals(result.content().get("selectedId")))
                .findFirst()
                .orElseThrow();
        var agents = new ProcurementAgents(writer);
        var proof = new HashMap<>(result.proof());
        if (Set.of("SIDE_EXPOSURE", "TIED_EXPOSURE").contains(start.input().get("roleFixture")))
            proof.put("deliveredInputId", agents.externalText(start).id().toString());
        return agents.recordComparison(start, offers, choice, proof);
    }
}
