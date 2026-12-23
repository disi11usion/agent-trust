package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Assessment;
import com.agenttrust.task.Task;
import com.agenttrust.trace.TraceService.GraphIntegrity;
import java.time.DateTimeException;
import java.util.*;
import java.util.function.Function;

/** The owner may inspect a damaged graph. This fallback is never used by command or approval paths. */
record ExternalHistory(ExternalRun run, GraphIntegrity integrity) {
    static ExternalHistory inspect(
            Task task,
            List<Evidence> events,
            List<Evidence.Edge> edges,
            ActionDomain domain,
            EvidenceVerifier verifier,
            TraceReconstructor reconstructor,
            Function<TraceReport, Assessment> assess) {
        var grant = events.reversed().stream()
                .filter(e -> e.eventType() == AUTHORIZE)
                .findFirst()
                .orElse(null);
        var root = events.getFirst();
        try {
            var graph = new EvidenceGraph(task.id(), events.getLast().id(), events, edges);
            var integrity = verifier.verify(graph, domain.id());
            var issues = new ArrayList<>(integrity.unverifiedSegments());
            if (!task.userId().equals(root.output().get("user"))
                    || !task.originalRequest().equals(root.output().get("request"))) issues.add("SNAPSHOT_MISMATCH");
            if (!integrity.trusted() || !issues.isEmpty()) {
                if (issues.isEmpty()) issues.add("UNTRUSTED_EVIDENCE");
                return broken(events, grant, List.copyOf(issues));
            }
            var verified = new GraphIntegrity(true, List.of());
            if (grant == null
                    || !Set.of("57", "58", "59").contains(root.output().getOrDefault("intakeVersion", "")))
                return new ExternalHistory(null, verified);
            var target = events.reversed().stream()
                    .filter(e -> e.eventType() == EXEC_REQ
                            && grant.authorizationId().equals(e.authorizationId())
                            && (!"58".equals(root.output().getOrDefault("intakeVersion", ""))
                                    || "CREATE_ORDER".equals(e.action())))
                    .findFirst()
                    .orElse(null);
            var report = target == null
                    ? null
                    : reconstructor.describe(domain, task.id(), target.id(), graph, integrity, _ -> {});
            var payment = "58".equals(root.output().getOrDefault("intakeVersion", ""))
                    ? events.reversed().stream()
                            .filter(e -> e.eventType() == EXEC_REQ
                                    && "PAY".equals(e.action())
                                    && grant.authorizationId().equals(e.authorizationId()))
                            .findFirst()
                            .map(e -> reconstructor.describe(domain, task.id(), e.id(), graph, integrity, _ -> {}))
                            .orElse(null)
                    : null;
            return new ExternalHistory(
                    ExternalRun.read(
                            domain,
                            graph,
                            grant,
                            report,
                            report == null ? null : assess.apply(report),
                            payment,
                            payment == null ? null : assess.apply(payment)),
                    verified);
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException | DateTimeException malformed) {
            return broken(events, grant, List.of("MALFORMED_EVIDENCE"));
        }
    }

    private static ExternalHistory broken(List<Evidence> events, Evidence grant, List<String> issues) {
        return new ExternalHistory(ExternalRun.untrusted(events, grant), new GraphIntegrity(false, issues));
    }
}
