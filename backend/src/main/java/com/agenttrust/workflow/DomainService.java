package com.agenttrust.workflow;

import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.shared.Preconditions;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A domain's own workflow steps, reachable over HTTP by the task's domain id. Each implementation runs its agents
 * between {@link TaskWorkflow#confirm} and the gateway, with demo inputs named by an opaque string.
 */
public interface DomainService {
    String domainId();

    CriticalGateway.Outcome confirm(UUID task, String user, int version, String inputs);

    CriticalGateway.Outcome recover(UUID task, String user, int version, String inputs);

    /** Approves a request held for confirmation into a replacement grant. Domains without approval reject it. */
    default CriticalGateway.Outcome approve(UUID task, String user, int version, UUID eventId, String requestHash) {
        Preconditions.require(false);
        return null;
    }

    /** Parses a demo input name, rejecting anything this domain does not offer. */
    static <E extends Enum<E>> E scenario(Class<E> type, String name) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown inputs");
        }
    }
}
