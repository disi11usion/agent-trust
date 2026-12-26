package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.ledger.FieldProvenance.Transfer;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

public record Inspection(
        Stored call,
        Contract.Action action,
        List<Review.Finding> findings,
        String witnessAgent,
        Map<String, String> forwarded) {
    public Inspection(Stored call, Contract.Action action, List<Review.Finding> findings, String witnessAgent) {
        this(call, action, List.copyOf(findings), witnessAgent, forwarded(call));
    }

    public static Map<String, String> forwarded(Stored call) {
        var sent = new HashMap<String, String>();
        for (var input : call.body().get("inputs")) {
            var event = id(input, "event");
            fields(input.get("fields")).forEach((name, value) -> sent.put(event + "." + name, value));
        }
        return Map.copyOf(sent);
    }

    // Review has already restricted cross-event references to signed used/selected inputs.
    public Transfer transfer(Review.Finding finding, String ref) {
        var origin = action.output().get(finding.field()).origin();
        var original = finding.sources().get(ref);
        boolean required = switch (origin) {
            case "copied", "selected" -> finding.sources().size() == 1;
            case "computed" -> true;
            default -> false;
        };
        if (!required || original == null || !Contract.valid("uuid", ref.substring(0, ref.indexOf('.')))) return null;
        var sent = forwarded.get(ref);
        return sent == null ? Transfer.MISSING : sent.equals(original) ? Transfer.MATCHED : Transfer.DRIFT;
    }
}
