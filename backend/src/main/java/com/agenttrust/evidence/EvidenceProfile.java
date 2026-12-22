package com.agenttrust.evidence;

import java.util.Set;

/**
 * What the evidence layer needs to know about the action domain it records.
 *
 * @param id signed into every checkpoint; changing it invalidates existing signatures
 * @param unscopedActions actions the designated role may accept without a granted permission (e.g. planning)
 * @param proposalOnlyActions actions an agent may accept without permission to propose a request
 *     that the gateway then rules on (e.g. an order that still needs user approval)
 */
public record EvidenceProfile(
        String id,
        Set<String> unscopedActions,
        Set<String> proposalOnlyActions,
        java.util.function.Function<String, String> roleAction,
        ToolScope toolScope) {
    public EvidenceProfile {
        unscopedActions = Set.copyOf(unscopedActions);
        proposalOnlyActions = Set.copyOf(proposalOnlyActions);
    }
}
