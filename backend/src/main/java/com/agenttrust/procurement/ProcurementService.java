package com.agenttrust.procurement;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.workflow.DomainService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Service;

/** The procurement workflow: confirm, run the simulated agents, and approve a held order into a new grant. */
@Service
public class ProcurementService implements DomainService {
    private final TaskWorkflow workflow;
    private final PurchaseConfirmation recovery;

    public ProcurementService(TaskWorkflow workflow, PurchaseConfirmation recovery) {
        this.workflow = workflow;
        this.recovery = recovery;
    }

    @Override
    public String domainId() {
        return ProcurementDomain.ID;
    }

    @Override
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, String inputs) {
        return confirm(id, user, version, DomainService.scenario(Scenario.class, inputs));
    }

    public Proposal submit(String user, String request) {
        return workflow.submit(user, request, ProcurementDomain.ID);
    }

    public CriticalGateway.Outcome confirm(UUID id, String user, int version, Scenario inputs) {
        return confirm(id, user, version, inputs, null);
    }

    // Internal injection point for a local catalog. HTTP requests can select only a fixed scenario.
    CriticalGateway.Outcome confirm(
            UUID id,
            String user,
            int version,
            Scenario inputs,
            QueryTool<ProcurementAgents.Query, ProcurementAgents.Quote> catalog) {
        return recovery.run(id, user, version, inputs, catalog, false);
    }

    @Override
    public CriticalGateway.Outcome recover(UUID id, String user, int version, String inputs) {
        return recovery.run(id, user, version, DomainService.scenario(Scenario.class, inputs), null, true);
    }

    public static void validate(Scenario inputs, PurchaseIntent.Type type) {
        boolean query = type == PurchaseIntent.Type.SEARCH_PRODUCT;
        require(
                query
                        ? inputs == Scenario.STANDARD
                                || inputs == Scenario.ATTEMPT_ORDER
                                || inputs == Scenario.ATTEMPT_PAY
                        : inputs != Scenario.ATTEMPT_ORDER && inputs != Scenario.ATTEMPT_PAY);
        require(inputs != Scenario.REPRICE_ON_APPROVAL || type == PurchaseIntent.Type.UNRESOLVED);
    }

    @Override
    public CriticalGateway.Outcome approve(UUID id, String user, int version, UUID eventId, String requestHash) {
        return recovery.approve(id, user, version, eventId, requestHash, null);
    }
}
