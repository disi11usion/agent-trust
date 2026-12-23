package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceVerifier;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;

@Component
public final class TraceReconstructor {
    private final EvidenceVerifier verifier;

    public TraceReconstructor(EvidenceVerifier verifier) {
        this.verifier = verifier;
    }

    public TraceReport reconstruct(
            ActionDomain domain, UUID task, UUID current, List<Evidence> timeline, List<Edge> edges) {
        return reconstruct(domain, task, current, timeline, edges, _ -> {});
    }

    public TraceReport reconstruct(
            ActionDomain domain,
            UUID task,
            UUID current,
            List<Evidence> timeline,
            List<Edge> edges,
            Consumer<String> milestone) {
        var graph = new EvidenceGraph(task, current, timeline, edges);
        milestone.accept("graph");
        var integrity = verifier.verify(graph, domain.id(), milestone);
        return describe(domain, task, current, graph, integrity, milestone);
    }

    public TraceReport describe(
            ActionDomain domain,
            UUID task,
            UUID current,
            EvidenceGraph graph,
            EvidenceVerifier.Integrity integrity,
            Consumer<String> milestone) {
        graph.trace(current);
        milestone.accept("traversal");
        var timeline = graph.timeline;
        var edges = graph.edges;
        Evidence request = graph.nodes.get(current);
        var required = new ArrayList<String>();
        var findings = new ArrayList<Finding>();
        var lineage = List.<Lineage>of();
        Evidence root = timeline.isEmpty() ? null : timeline.getFirst();
        Predicate<Evidence> causal = e -> graph.ancestors.contains(e.id());
        Evidence auth = timeline.stream()
                .filter(causal)
                .filter(e -> e.eventType() == AUTHORIZE)
                .findFirst()
                .orElse(null);
        boolean external = root != null && root.schemaVersion() == Evidence.EXTERNAL;
        if (request == null
                || !Set.of(EXEC_REQ, FAILURE).contains(request.eventType())
                || !external && request != timeline.getLast()) required.add("EXEC_REQ");
        if (auth == null) required.add("AUTHORIZE");
        Map<String, List<UUID>> paths = Map.of();
        Map<UUID, CallState> states = Map.of();
        if (integrity.trusted() && required.isEmpty()) {
            var expires = java.time.Instant.parse(auth.output().get("expires"));
            boolean revoked = false;
            for (var e : timeline) {
                if (!auth.authorizationId().equals(e.authorizationId())) continue;
                if (e.eventType() == REVOKE) revoked = true;
                if (causal.test(e) && (revoked || !e.occurredAt().isBefore(expires)))
                    findings.add(new Finding(
                            "STALE_AUTHORIZATION",
                            e.id(),
                            expires.toString(),
                            revoked ? "REVOKED" : e.occurredAt().toString()));
            }
            if (request.eventType() == FAILURE) {
                String reason = request.output().get("error");
                if (reason == null || reason.isBlank()) required.add("FAILURE_REASON");
                else
                    findings.add(new Finding(
                            reason,
                            current,
                            request.output().get("expected"),
                            request.output().get("actual")));
                if (!domain.roleAction(request.agentId()).equals(request.action())) required.add("FAILURE_ROLE");
            }
            boolean settlement =
                    external && Set.of("58", "59").contains(root.output().getOrDefault("intakeVersion", ""));
            if (external) {
                boolean proposal = request.eventType() == EXEC_REQ
                        && domain.evidenceProfile().proposalOnlyActions().contains(request.action())
                        && domain.approvalReason(auth.output(), request).isPresent();
                states = CallEvidence.check(
                        graph,
                        required,
                        findings,
                        proposal ? request.parentEventId() : null,
                        auth,
                        settlement ? request.eventNo() : Long.MAX_VALUE);
            }
            var business = settlement ? graph.prefix(request) : graph;
            if (business != graph) business.trace(current);
            domain.checkEvidence(business, auth, required, findings);
            milestone.accept("branches");
            lineage = domain.lineage(graph, auth, request);
            for (var item : lineage) {
                if (item.sources().isEmpty()) required.add("SOURCE:" + item.field());
                if (item.verification() != Verification.VERIFIED) {
                    String expected = item.sources().size() == 1
                            ? item.sources().getFirst().value()
                            : "VERIFIED";
                    findings.add(new Finding(
                            item.verification() + "_" + item.field(),
                            item.eventId(),
                            expected,
                            item.value(),
                            item.field()));
                }
            }
            paths = ParameterLineage.paths(current, lineage);
            var index = paths;
            findings.replaceAll(f -> f.locate(graph.nodes.get(f.eventId()), graph.dependencies(f.eventId()), index));
            milestone.accept("lineage");
        }
        boolean complete = integrity.trusted() && required.isEmpty();
        return new TraceReport(
                task,
                current,
                !integrity.trusted() ? Status.INVALID : complete ? Status.COMPLETE : Status.PARTIAL,
                root,
                auth,
                request,
                timeline,
                edges,
                Collections.unmodifiableSet(new LinkedHashSet<>(graph.ancestors)),
                edges.stream()
                        .filter(e -> graph.ancestors.contains(e.eventId()))
                        .toList(),
                timeline.stream().filter(causal.negate()).map(Evidence::id).toList(),
                timeline.stream()
                        .filter(e -> Set.of(RETRY, FAILURE).contains(e.eventType()))
                        .map(Evidence::id)
                        .toList(),
                timeline.stream()
                        .filter(e ->
                                Set.of(ROOT, AUTHORIZE, REPLAN, REVOKE, CANCEL).contains(e.eventType()))
                        .map(Evidence::id)
                        .toList(),
                Collections.unmodifiableSet(
                        new TreeSet<>(timeline.stream().map(Evidence::agentId).toList())),
                lineage,
                integrity,
                complete,
                List.copyOf(required),
                List.copyOf(findings),
                integrity.trusted()
                                && auth != null
                                && request != null
                                && (external || request == timeline.getLast())
                                && request.eventType() == EXEC_REQ
                        ? UntrustedInputAnalysis.resolve(graph, request, lineage)
                        : List.of(),
                request == null || request.eventType() == FAILURE ? null : request.requestHash(),
                request == null ? null : external ? timeline.getLast().historyHash() : request.historyHash(),
                paths,
                states);
    }
}
