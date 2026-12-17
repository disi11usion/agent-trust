package com.agenttrust.domain;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceProfile;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.trace.TraceReport.Finding;
import com.agenttrust.trace.TraceReport.Lineage;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Everything the evidence core needs to know about one kind of agent work.
 *
 * <p>The core records, signs, verifies and reconstructs evidence without knowing what the agents do. A domain
 * supplies the rules that give a reconstructed trace its meaning: which actions have side effects, which inputs a
 * request must have been derived from, which policy limits apply to a request, and how recorded side effects are
 * reconciled. Procurement is the first implementation.
 */
public interface ActionDomain {
    /** Profile signed into checkpoints, plus actions that may be accepted without a permission. */
    EvidenceProfile evidenceProfile();

    /** Actions whose requests must pass the gateway. */
    Set<String> sideEffectActions();

    /** The single action a delegated agent role may perform, or an empty string for an unknown role. */
    String roleAction(String agentId);

    /** Fields every side-effect request carries; the approval check compares them one by one. */
    List<String> requestFields();

    /** Adds missing-evidence codes and findings for the causal prefix of the target request. */
    void checkEvidence(EvidenceGraph graph, Evidence authorization, List<String> missing, List<Finding> findings);

    /** Recovers where each request field came from, hop by hop. */
    List<Lineage> lineage(EvidenceGraph graph, Evidence authorization, Evidence request);

    /** Policy findings for one causal side-effect request against the confirmed scope. */
    List<Finding> checkRequest(Evidence request, Map<String, String> scope);

    /** Reason code when an otherwise valid request still needs the user's explicit approval. */
    Optional<String> approvalReason(Map<String, String> scope, Evidence request);

    /** Read-only view of the side effects recorded for a task, for {@link ExecutionCheck#verify}. */
    ExecutionCheck.Ledger ledger(UUID taskId);
}
