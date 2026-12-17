package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.workflow.DomainService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Runs the simulated scheduling agents between confirmation and the gateway. */
@Service
public class SchedulingService implements DomainService {
    /** Fixed demo faults, like procurement's scenarios. */
    public enum Scenario {
        STANDARD,
        OMIT_LAST_ATTENDEE,
        LATE_SLOT
    }

    /** Deterministic demo calendars. Unknown attendees are free all day. */
    static final Map<String, String> CALENDAR = Map.of(
            "ann", "09:00-10:00,13:00-14:00",
            "bob", "09:30-11:00",
            "cai", "11:00-12:00");

    private final TaskWorkflow workflow;
    private final CriticalGateway gateway;
    private final Telemetry telemetry;

    public SchedulingService(TaskWorkflow workflow, CriticalGateway gateway, Telemetry telemetry) {
        this.workflow = workflow;
        this.gateway = gateway;
        this.telemetry = telemetry;
    }

    @Override
    public String domainId() {
        return SchedulingDomain.ID;
    }

    @Override
    @Transactional
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, String inputs) {
        return confirm(id, user, version, DomainService.scenario(Scenario.class, inputs));
    }

    public Proposal submit(String user, String request) {
        return workflow.submit(user, request, SchedulingDomain.ID);
    }

    @Transactional
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, Scenario inputs) {
        return confirm(
                id,
                user,
                version,
                inputs,
                q -> new SchedulingAgents.Availability(q, CALENDAR.getOrDefault(q.attendee(), "")));
    }

    @Transactional
    public CriticalGateway.Outcome confirm(
            UUID id,
            String user,
            int version,
            Scenario inputs,
            Function<SchedulingAgents.Lookup, SchedulingAgents.Availability> calendar) {
        var confirmed = workflow.confirm(id, user, version, SchedulingDomain.ID);
        var auth = confirmed.authorization();
        var agents = new SchedulingAgents(confirmed.writer(), telemetry, 2000);
        var lookups = agents.lookup(auth, calendar);
        var failure = lookups.stream().filter(e -> e.eventType() == FAILURE).findFirst();
        if (failure.isPresent()) return workflow.failed(confirmed.task(), failure.get());
        List<Evidence> used = inputs == Scenario.OMIT_LAST_ATTENDEE ? lookups.subList(0, lookups.size() - 1) : lookups;
        var scope = auth.output();
        int minutes = Integer.parseInt(scope.get("durationMinutes"));
        var scheduled = agents.schedule(
                auth,
                used,
                busy -> inputs == Scenario.LATE_SLOT
                        ? java.time.LocalTime.parse(scope.get("windowEnd"))
                                .minusMinutes(minutes)
                                .toString()
                        : Slots.earliest(scope.get("windowStart"), scope.get("windowEnd"), minutes, busy)
                                .orElseThrow()
                                .start()
                                .toString());
        var request = agents.propose(scheduled);
        return gateway.enter(confirmed.task(), request.id(), inputs.name());
    }
}
