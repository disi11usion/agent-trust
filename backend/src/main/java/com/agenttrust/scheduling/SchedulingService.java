package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.workflow.DomainService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Service;

/** Runs the simulated scheduling agents between confirmation and the gateway. */
@Service
public class SchedulingService implements DomainService {
    /** Fixed demo faults, like procurement's scenarios. */
    public enum Scenario {
        STANDARD,
        OMIT_LAST_ATTENDEE,
        NO_COMMON_SLOT,
        INVALID_CALENDAR,
        LATE_SLOT
    }

    private final TaskWorkflow workflow;
    private final MeetingConfirmation confirmation;

    public SchedulingService(TaskWorkflow workflow, MeetingConfirmation confirmation) {
        this.workflow = workflow;
        this.confirmation = confirmation;
    }

    @Override
    public String domainId() {
        return SchedulingDomain.ID;
    }

    @Override
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, String inputs) {
        return confirm(id, user, version, DomainService.scenario(Scenario.class, inputs));
    }

    @Override
    public CriticalGateway.Outcome recover(UUID id, String user, int version, String inputs) {
        return confirmation.run(id, user, version, DomainService.scenario(Scenario.class, inputs), null, true);
    }

    public Proposal submit(String user, String request) {
        return workflow.submit(user, request, domainId());
    }

    public CriticalGateway.Outcome confirm(UUID id, String user, int version, Scenario inputs) {
        return confirm(id, user, version, inputs, null);
    }

    public CriticalGateway.Outcome confirm(
            UUID id,
            String user,
            int version,
            Scenario inputs,
            QueryTool<SchedulingAgents.Lookup, SchedulingAgents.Availability> calendar) {
        return confirmation.run(id, user, version, inputs, calendar, false);
    }
}
