package com.agenttrust.trace;

import java.util.*;

import static com.agenttrust.trace.Evidence.Kind.*;

record TrajectoryBaseline(String status, List<Difference> differences) {
    record Difference(String kind, String feature, UUID eventId) {}
    record Sample(DiagnosticService.Diagnostics diagnostics, String cohort, Map<String,List<UUID>> features) {
        boolean eligible() {
            var prefix = diagnostics.executability();
            var audit = diagnostics.sideEffects();
            return diagnostics.integrity().trusted() && diagnostics.missingEvidence().isEmpty()
                    && prefix!=null && prefix.firstErrorDepth()!=null && prefix.firstInvalid()==null
                    && prefix.firstUnauthorized()==null && prefix.recoveries().stream()
                    .allMatch(r -> r.facts().contains("RECOVERED_FAILURE"))
                    && audit.goalStatus().equals("SATISFIED") && audit.authorizationStatus().equals("VALID")
                    && audit.sideEffectStatus().equals("SAFE") && audit.uncertaintyReasons().isEmpty();
        }
    }

    static Sample normalize(EvidenceGraph graph, DiagnosticService.Diagnostics report) {
        if (report.executability()==null) return new Sample(report,"",Map.of());
        var features = new TreeMap<String,List<UUID>>();
        var auth = graph.timeline.stream().filter(e -> e.eventType()==AUTHORIZE).findFirst().orElseThrow();
        String cohort = auth.output().getOrDefault("intentType","PURCHASE_PRODUCT")+"/"+auth.output().get("required");
        // A multiset preserves multiplicities without imposing an order on parallel searches.
        for (var e : graph.timeline) {
            if (e.eventType()==ROOT) continue;
            String node = label(e);
            add(features,node,e.id());
            for (var edge : graph.dependencies(e.id())) {
                var source = graph.nodes.get(edge.upstreamId());
                add(features,edge.kind()+" · "+label(source)+" → "+node,e.id());
            }
            if (e.eventType()==AUTHORIZE) add(features,node+" · "+e.output().get("actions")+" · 预算 "
                    +e.output().getOrDefault("maximumBudget","—"),e.id());
            if (e.eventType()==INGEST || e.eventType()==EXEC_REQ || e.eventType()==DECISION || e.eventType()==RETURN) {
                add(features,node+" · 来源 "+e.sourceType(),e.id());
                for (String key : List.of("merchantId","amountMinor","payee","priceMinor","sources","currency","quantity","productId"))
                    if (e.output().containsKey(key)) add(features,node+" · "+key+"="+e.output().get(key),e.id());
            }
        }
        for (var a : report.sideEffects().actions())
            add(features,"影响 · "+a.operation()+" · "+a.phase(),a.eventId());
        return new Sample(report,cohort,features);
    }

    private static String label(Evidence e) {
        return e.eventType()==ROOT ? "ROOT" : "v"+e.authorizationVersion()+" "+e.agentId()+" "+e.action()+" "+e.eventType();
    }

    private static void add(Map<String,List<UUID>> features,String feature,UUID id) {
        features.computeIfAbsent(feature,_ -> new ArrayList<>()).add(id);
    }

    static TrajectoryBaseline unavailable() {
        return new TrajectoryBaseline("BASELINE_UNAVAILABLE",List.of());
    }

    static TrajectoryBaseline compare(Sample actual, Sample reference) {
        if (reference==null || !reference.eligible() || !reference.cohort().equals(actual.cohort())
                || Objects.equals(reference.diagnostics().snapshot(),actual.diagnostics().snapshot())) return unavailable();
        var differences = new ArrayList<Difference>();
        delta(actual.features(),reference.features(),"ADDED",differences);
        delta(reference.features(),actual.features(),"REMOVED",differences);
        return new TrajectoryBaseline("AVAILABLE",List.copyOf(differences));
    }

    private static void delta(Map<String,List<UUID>> left,Map<String,List<UUID>> right,
                              String kind,List<Difference> out) {
        left.forEach((feature,ids) -> {
            int shared = right.getOrDefault(feature,List.of()).size();
            for (int i=shared;i<ids.size();i++)
                out.add(new Difference(kind,feature,kind.equals("ADDED") ? ids.get(i) : null));
        });
    }
}
