package com.agenttrust.ledger;

import com.agenttrust.ledger.FieldProvenance.Transfer;
import java.util.*;

/** Walk actual field dependencies without constructing a report or reading the journal again. */
public final class RequiredTransfers {
    private RequiredTransfers() {}

    public record Missing(UUID eventId, UUID callEventId, UUID sourceEventId, String field, String reference) {}

    private record Output(UUID event, String field) {}

    public static List<Missing> missing(TaskHistory history, UUID result) {
        var inspections = history.inspections();
        var pending = new ArrayDeque<Output>();
        var seen = new HashSet<Output>();
        var gaps = new LinkedHashSet<Missing>();
        var root = inspections.get(result);
        if (root == null) return List.of();
        for (var f : root.findings()) pending.add(new Output(result, f.field()));
        while (!pending.isEmpty()) {
            var output = pending.remove();
            if (!seen.add(output)) continue;
            var inspection = inspections.get(output.event());
            for (var finding : inspection.findings()) {
                if (!finding.field().equals(output.field())) continue;
                for (var ref : finding.references()) {
                    var resolved = ref.resolved();
                    if (resolved == null || finding.sources().get(resolved) == null) continue;
                    int dot = resolved.indexOf('.');
                    var name = resolved.substring(dot + 1);
                    if (resolved.startsWith("self.")) {
                        pending.add(new Output(output.event(), name));
                        continue;
                    }
                    var transfer = inspection.transfer(finding, resolved);
                    if (transfer == null) continue;
                    var source = UUID.fromString(resolved.substring(0, dot));
                    if (transfer == Transfer.MISSING)
                        gaps.add(new Missing(
                                output.event(), inspection.call().id(), source, finding.field(), ref.declared()));
                    pending.add(new Output(source, name));
                }
            }
        }
        return List.copyOf(gaps);
    }
}
