package com.agenttrust.gateway;

/** Gateway decision for a critical request. */
public enum Verdict {
    ALLOW,
    DENY,
    REQUIRE_APPROVAL
}
