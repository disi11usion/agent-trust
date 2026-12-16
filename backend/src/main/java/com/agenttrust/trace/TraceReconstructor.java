package com.agenttrust.trace;

import java.util.*;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import static com.agenttrust.trace.Evidence.*;
import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

@Component
final class TraceReconstructor {
    private final EvidenceVerifier verifier;

    TraceReconstructor(EvidenceVerifier verifier) {
        this.verifier = verifier;
    }

    TraceReport reconstruct(UUID task, UUID current, List<Evidence> timeline, List<Edge> edges) {
        return reconstruct(task,current,timeline,edges,_ -> {});
    }

    TraceReport reconstruct(UUID task, UUID current, List<Evidence> timeline, List<Edge> edges,
                            java.util.function.Consumer<String> milestone) {
        var graph = new EvidenceGraph(task,current,timeline,edges);
        milestone.accept("graph");
        var integrity = verifier.verify(graph,milestone);
        return describe(task,current,graph,integrity,milestone,false);
    }

    // A verified full graph authenticates all its prefixes. Only rebuild the selected ancestor set.
    TraceReport businessSnapshot(EvidenceGraph full, EvidenceVerifier.Integrity integrity, Evidence current) {
        if (!integrity.trusted()) throw new IllegalArgumentException("Unverified graph");
        var prefix = full.timeline.subList(0,Math.toIntExact(current.eventNo()));
        var edges = prefix.stream().flatMap(e -> full.dependencies(e.id()).stream()).toList();
        var graph = new EvidenceGraph(current.taskId(),current.id(),prefix,edges);
        return describe(current.taskId(),current.id(),graph,integrity,_ -> {},true);
    }

    private TraceReport describe(UUID task, UUID current, EvidenceGraph graph, EvidenceVerifier.Integrity integrity,
                                 java.util.function.Consumer<String> milestone, boolean allowQuery) {
        var timeline = graph.timeline;
        var edges = graph.edges;
        Evidence request = graph.nodes.get(current);
        var required = new ArrayList<String>();
        var findings = new ArrayList<Finding>();
        var lineage = List.<Lineage>of();
        Evidence root = timeline.isEmpty() ? null : timeline.getFirst();
        Predicate<Evidence> causal = e -> graph.ancestors.contains(e.id());
        Evidence auth = timeline.stream().filter(causal).filter(e -> e.eventType()==AUTHORIZE).findFirst().orElse(null);
        if (request==null || (request.eventType()!=EXEC_REQ && !(allowQuery && request.eventType()==RETURN
                && "COMPARE".equals(request.action()))) || request!=timeline.getLast()) required.add("EXEC_REQ");
        if (auth==null) required.add("AUTHORIZE");
        if (integrity.trusted() && required.isEmpty()) {
            compare(graph,auth,required,findings);
            milestone.accept("branches");
            lineage = ParameterLineage.recover(graph,auth,request);
            for (var item : lineage) {
                if (!item.verification().equals("VERIFIED")) {
                    String expected = item.sources().size()==1 ? item.sources().getFirst().value() : "VERIFIED";
                    findings.add(new Finding(item.verification()+"_"+item.field(),item.eventId(),expected,item.value()));
                }
            }
            milestone.accept("lineage");
            for (var event : timeline) {
                if (!causal.test(event) || event.eventType()!=EXEC_REQ) continue;
                var data = graph.sources(event,Relation.DATA);
                Kind needed = event.action().equals("PAY") ? EXEC_RESULT : RETURN;
                if (data.stream().noneMatch(d -> d.eventType()==needed)) required.add(needed.name());
            }
        }
        boolean complete = integrity.trusted() && required.isEmpty();
        return new TraceReport(task,current,!integrity.trusted() ? "INVALID" : complete ? "COMPLETE" : "PARTIAL",
                root,auth,request,timeline,edges,graph.ancestors,
                edges.stream().filter(e -> graph.ancestors.contains(e.eventId())).toList(),
                timeline.stream().filter(causal.negate()).map(Evidence::id).toList(),
                timeline.stream().filter(e -> Set.of(RETRY,FAILURE).contains(e.eventType())).map(Evidence::id).toList(),
                timeline.stream().filter(e -> Set.of(ROOT,AUTHORIZE,REPLAN,REVOKE,CANCEL).contains(e.eventType()))
                        .map(Evidence::id).toList(),
                new TreeSet<>(timeline.stream().map(Evidence::agentId).toList()),lineage,integrity,complete,
                List.copyOf(required),List.copyOf(findings),request==null ? null : request.requestHash(),
                request==null ? null : request.historyHash());
    }

    private void compare(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var comparisons = graph.timeline.stream().filter(e -> graph.ancestors.contains(e.id())
                && e.eventType()==DECISION && e.action().equals("COMPARE")).toList();
        if (comparisons.size()!=1) {
            missing.add("COMPARISON");
            return;
        }
        var comparison = comparisons.getFirst();
        var used = graph.sources(comparison,Relation.DECISION);
        var selected = graph.sources(comparison,Relation.DATA);
        if (selected.size()!=1 || !used.containsAll(selected)) missing.add("SELECTED_INPUT");
        var referencedQuotes = new HashSet<UUID>();
        for (var returned : used) {
            var data = graph.sources(returned,Relation.DATA);
            if (returned.eventType()!=RETURN || data.size()!=1 || data.getFirst().eventType()!=INGEST
                    || !returned.agentId().equals(data.getFirst().agentId())) {
                missing.add("QUOTE_SOURCE");
            } else {
                referencedQuotes.add(data.getFirst().id());
            }
        }
        long minimum = Long.MAX_VALUE;
        for (String merchant : auth.output().get("required").split(",")) {
            var quotes = graph.timeline.stream().filter(e -> e.eventType()==INGEST
                    && e.sourceType()==Source.TRUSTED_TOOL && e.agentId().equals("SearchAgent-"+merchant)
                    && merchant.equals(e.output().get("merchantId")) && auth.authorizationId().equals(e.authorizationId())
                    && List.of("productId","currency","quantity").stream()
                        .allMatch(field -> auth.output().get(field).equals(e.output().get(field)))).toList();
            if (quotes.isEmpty()) missing.add("QUOTE:" + merchant);
            for (var quote : quotes) {
                if (!referencedQuotes.contains(quote.id())) {
                    missing.add("DECISION_INPUT:" + merchant);
                    findings.add(new Finding("OMITTED_QUOTE",comparison.id(),quote.id().toString(),null));
                } else minimum = Math.min(minimum,ParameterLineage.total(quote));
            }
        }
        if (minimum!=Long.MAX_VALUE && minimum!=Long.parseLong(comparison.output().get("amountMinor"))) {
            findings.add(new Finding("NOT_LOWEST",comparison.id(),Long.toString(minimum),comparison.output().get("amountMinor")));
        }
    }
}
