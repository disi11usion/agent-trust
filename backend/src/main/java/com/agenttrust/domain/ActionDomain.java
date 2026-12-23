package com.agenttrust.domain;

import com.agenttrust.authorization.Grant;
import com.agenttrust.authorization.Intent;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceProfile;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Executor;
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
 * <p>The core records, signs, verifies and reconstructs evidence, and the gateway rules on side effects, without
 * knowing what the agents do. A domain supplies the rules that give a reconstructed trace its meaning: how a request
 * becomes a scope, which actions have side effects, which inputs a request must have been derived from, which
 * policy limits apply to a request, and how side effects are written and reconciled. Each task records the id of
 * its domain, and {@link DomainRegistry} resolves it.
 */
public interface ActionDomain {
    /** Profile signed into checkpoints, plus actions that may be accepted without a permission. */
    EvidenceProfile evidenceProfile();

    default String id() {
        return evidenceProfile().id();
    }

    /** Bump both domains for shared graph, authorization, provenance or policy changes. */
    String rulesVersion();

    /** Read-only interpretation can differ from the version accepted by the internal gateway. */
    default String reviewRules(Evidence root) {
        return rulesVersion();
    }

    // Scope --------------------------------------------------------------------------------------------

    /** Parses a user request into the scope proposed for confirmation; rejects unsupported text. */
    Intent intent(String request);

    /**
     * The replacement scope after the user approves {@code candidate}, a request the gateway held for approval.
     * Empty when this domain never replaces an authorization.
     */
    Optional<Intent> approvedIntent(String request, Evidence candidate);

    /**
     * Fields signed into the AUTHORIZE event for {@code grant}. Reconstruction recomputes this from the stored
     * rows and denies the request when it differs from the signed snapshot.
     */
    Map<String, String> authorizationScope(String request, Intent intent, Grant grant, Evidence candidate);

    /** Rebuild stored intent facts from a signed grant without parsing the request again. */
    Intent recordedIntent(Evidence authorization);

    // Rules --------------------------------------------------------------------------------------------

    /** Actions whose requests must pass the gateway. */
    Set<String> sideEffectActions();

    /** The single action a delegated agent role may perform, or an empty string for an unknown role. */
    String roleAction(String agentId);

    /** Most agents return a value or propose an execution request after deciding. */
    default boolean decisionEndsCall(String action) {
        return false;
    }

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

    // Side effects -------------------------------------------------------------------------------------

    /** Writes side effects for requests the gateway allowed. */
    Executor executor();

    /** Read-only view of the side effects recorded for a task, for {@link ExecutionCheck#verify}. */
    ExecutionCheck.Ledger ledger(UUID taskId);
}
