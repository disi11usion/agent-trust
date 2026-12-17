package com.agenttrust.gateway;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A domain's side-effect ledger as the gateway sees it. The gateway reconstructs, rules on and records every
 * request; an executor only checks domain locks and writes the effect once the gateway has allowed it.
 *
 * <p>Every method runs inside the gateway's transaction, after the task row lock.
 */
public interface Executor {
    /** How a side-effect action reaches the gateway. */
    enum Stage {
        /** Proposed inside the confirmed workflow and ruled on immediately. */
        INLINE,
        /** Left pending for the user, who triggers it later; committing it completes the task. */
        FOLLOW_UP
    }

    Stage stage(String action);

    /**
     * Field of the signed EXEC_RESULT that names the committed ledger row. It must equal what
     * {@link ExecutionCheck.Ledger#confirm} returns for that row.
     */
    String resourceField(String action);

    /** Deny code when an allowed request no longer matches the domain's locked state, else empty. */
    default Optional<String> precondition(Evidence request) {
        return Optional.empty();
    }

    /** Writes the side effect and returns the fields signed into EXEC_RESULT, including the resource field. */
    Map<String, String> commit(Evidence request, String requestHash, UUID decisionId);

    /**
     * Proposes the next request after an inline commit, such as a payment after an order, or returns empty when
     * the task is finished. {@code inputs} is the opaque demo key the workflow passed to the gateway.
     */
    default Optional<Evidence> next(EvidenceRecorder writer, Evidence result, String inputs) {
        return Optional.empty();
    }
}
