package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.remote.RoleCalls;
import com.agenttrust.task.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
record PaymentProposal(CriticalGateway gateway, RecordedOutcome recorded, RoleCalls roles, TaskRepository tasks) {
    // Only a committed, authorized order can be the source of a payment proposal.
    SearchRound.Step order(Task task, Evidence request, UUID owner, Scenario scenario) {
        var job = new AtomicReference<RoleCalls.Job>();
        var outcome = gateway.enterAndDispatch(task, request.id(), scenario.name(), (writer, locked) -> {
            var args = new HashMap<>(locked.output());
            args.put("sourceId", locked.id().toString());
            var input = List.of(locked.output());
            var start = writer.accept("PaymentAgent", "PAY", locked, RoleCalls.arguments(args, input, scenario.name()));
            job.set(roles.issue(owner, start, input));
        });
        return job.get() == null ? new SearchRound.Done(outcome) : new SearchRound.Remote(job.get());
    }

    SearchRound.Done complete(Task task, List<Evidence> events, Evidence result) {
        var request = events.stream()
                .filter(e -> e.eventType() == EXEC_REQ
                        && "CREATE_ORDER".equals(e.action())
                        && e.authorizationId().equals(result.authorizationId()))
                .toList();
        require(request.size() == 1);
        boolean proposed = result.eventType() == EXEC_REQ;
        var outcome = recorded.committedInline(task, request.getFirst().id(), proposed ? result.id() : null);
        tasks.transition(task, proposed ? TaskStatus.RUNNING : TaskStatus.FAILED);
        return new SearchRound.Done(outcome);
    }
}
