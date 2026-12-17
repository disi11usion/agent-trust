package com.agenttrust.trace;

/** Gateway decision for a critical request. */
enum Verdict {
    ALLOW,
    DENY,
    REQUIRE_APPROVAL
}
