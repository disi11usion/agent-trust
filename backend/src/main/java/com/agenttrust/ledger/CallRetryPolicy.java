package com.agenttrust.ledger;

import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.Contract.Action;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import tools.jackson.databind.JsonNode;

record CallRetryPolicy(TaskHistory h, JsonNode n) {
    /** One retry of the same request, after a signed timeout or after the ticket expired in silence. */
    void check(Action action, String digest) {
        var prior = h.byId.get(id(n, "retryOf"));
        guard(prior != null && prior.version(h.version) && action.retry() == 1, 400, "REFERENCE");
        var first = h.call(prior);
        boolean sameCall = first != null
                && first.action().equals(action.name())
                && str(first.body(), "callee").equals(str(n, "callee"))
                && maybe(first.body(), "retryOf") == null
                && digest.equals(requestDigest(first.body()));
        guard(sameCall && !retried(first) && (failed(prior) || silent(prior, first)), 409, "RETRY");
    }

    private boolean retried(Stored first) {
        return h.current().stream()
                .anyMatch(s -> s.type().equals("ACCEPT")
                        && s.body().hasNonNull("retryOf")
                        && h.byId.get(id(s.body(), "retryOf")).attempt().equals(first.attempt()));
    }

    private static boolean failed(Stored prior) {
        return prior.type().equals("FAILURE") && prior.content().get("error").matches("TIMEOUT|RESULT_UNKNOWN");
    }

    private boolean silent(Stored prior, Stored first) {
        return (prior == first || prior.id().equals(first.event().parentEventId()))
                && num(first.reply(), "expiresAt") <= System.currentTimeMillis()
                && h.result(first.attempt()) == null
                && h.find("ACK", first.attempt()) == null;
    }
}
