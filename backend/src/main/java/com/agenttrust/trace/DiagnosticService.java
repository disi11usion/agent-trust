package com.agenttrust.trace;

import java.util.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.agenttrust.trace.Evidence.Kind.*;

@Service
class DiagnosticService {
    private final ProcurementRepository tasks;
    private final TraceService traces;
    private final EvidenceVerifier verifier;
    private final TraceReconstructor reconstructor;
    private final Telemetry telemetry;

    DiagnosticService(ProcurementRepository tasks, TraceService traces, EvidenceVerifier verifier,
                      TraceReconstructor reconstructor, Telemetry telemetry) {
        this.telemetry=telemetry;
        this.tasks=tasks;
        this.traces=traces;
        this.verifier=verifier;
        this.reconstructor=reconstructor;
    }

    record Diagnostics(EvidenceVerifier.Integrity integrity, String snapshot, PrefixAnalysis executability,
                       SideEffectAudit sideEffects, List<Attribution> hypotheses, List<String> missingEvidence,
                       TrajectoryBaseline baselineComparison) {
        Diagnostics withComparison(TrajectoryBaseline comparison) {
            return new Diagnostics(integrity,snapshot,executability,sideEffects,hypotheses,missingEvidence,comparison);
        }
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    Diagnostics analyze(UUID id, String user) {
        return analyze(id,user,null);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    Diagnostics analyze(UUID id, String user, UUID reference) {
        var actual = sample(id,user,reference!=null && !reference.equals(id));
        if (reference==null || reference.equals(id)) return actual.diagnostics();
        return actual.diagnostics().withComparison(TrajectoryBaseline.compare(actual,sample(reference,user,true)));
    }

    TrajectoryBaseline.Sample sample(UUID id,String user,boolean normalize) {
        return measure(id,user,normalize,_ -> {});
    }

    TrajectoryBaseline.Sample measure(UUID id,String user,boolean normalize,java.util.function.Consumer<String> milestone) {
        var task = tasks.owned(id,user);
        var history = traces.loadHistory(task);
        var events = history.events();
        milestone.accept("load");
        if (events.isEmpty()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);
        try {
            var tail = events.getLast();
            var graph = new EvidenceGraph(id,tail.id(),events,history.dependencies());
            milestone.accept("graph");
            var integrity = telemetry.observe("agenttrust.evidence.verify",() -> verifier.verify(graph,milestone));
            if (!integrity.trusted()) return incomplete(integrity,integrity.unverifiedSegments());
            var checks = new LinkedHashMap<UUID,Assessment>();
            var missing = new LinkedHashSet<String>();
            // The procurement protocol permits one approval followed by order and payment.
            boolean queryOnly = false;
            for (var e : events) {
                if (e.eventType()==AUTHORIZE) queryOnly="SEARCH_PRODUCT".equals(e.output().get("intentType"));
                boolean query = queryOnly && e.eventType()==RETURN && "COMPARE".equals(e.action());
                if (!query && e.eventType()!=EXEC_REQ) continue;
                if (checks.size()>=3) return incomplete(integrity,List.of("PROTOCOL_LIMIT"));
                var report = reconstructor.businessSnapshot(graph,integrity,e);
                var assessment = traces.assess(task,report);
                if (Set.of("SNAPSHOT_MISMATCH","INVALID_REPLACEMENT").contains(assessment.reasonCode()))
                    return incomplete(integrity,List.of(assessment.reasonCode()));
                checks.put(e.id(),assessment);
                missing.addAll(report.missingEvidence());
            }
            if (checks.isEmpty()) return incomplete(integrity,List.of("BUSINESS_RESULT"));
            var findings = checks.values().stream().flatMap(a -> a.findings().stream()).distinct().toList();
            milestone.accept("rules");
            var prefix = telemetry.observe("agenttrust.trajectory.analyze",() -> PrefixAnalysis.analyze(graph,findings));
            milestone.accept("prefix");
            var effects = SideEffectAudit.reconcile(graph,prefix,checks,history.decisions(),tasks.orders(id),tasks.payments(id));
            milestone.accept("audit");
            var diagnostics = new Diagnostics(integrity,tail.historyHash(),prefix,effects,
                    telemetry.observe("agenttrust.failure.attribute",() -> Attribution.verify(graph,checks,prefix,effects)),
                    List.copyOf(missing),TrajectoryBaseline.unavailable());
            milestone.accept("attribution");
            var sample = normalize ? TrajectoryBaseline.normalize(graph,diagnostics)
                    : new TrajectoryBaseline.Sample(diagnostics,"",Map.of());
            milestone.accept("normalize");
            return sample;
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException malformed) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,"Malformed evidence");
        }
    }

    private TrajectoryBaseline.Sample incomplete(EvidenceVerifier.Integrity integrity,List<String> missing) {
        var report = new Diagnostics(integrity,null,null,null,List.of(Attribution.insufficient("TRACE",missing)),
                missing,TrajectoryBaseline.unavailable());
        return new TrajectoryBaseline.Sample(report,"",Map.of());
    }
}
