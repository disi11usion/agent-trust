package com.agenttrust.domain;

import com.agenttrust.evidence.Evidence;

/** The domain identifies a ledger. The signed version identifies the rules that produced the evidence. */
public record RulesVersion(String recorded, String current, Status status) {
    public enum Status {
        MATCH,
        CHANGED,
        UNRECORDED,
        UNVERIFIED
    }

    public static RulesVersion inspect(ActionDomain domain, Evidence root, boolean trusted) {
        var current = domain.reviewRules(root);
        if (!trusted || root == null) return new RulesVersion(null, current, Status.UNVERIFIED);
        var recorded = root.output().get("rulesVersion");
        return new RulesVersion(
                recorded,
                current,
                recorded == null ? Status.UNRECORDED : current.equals(recorded) ? Status.MATCH : Status.CHANGED);
    }
}
