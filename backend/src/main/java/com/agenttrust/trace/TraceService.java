package com.agenttrust.trace;

import java.util.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.agenttrust.trace.ProcurementRepository.*;

@Service
class TraceService {
    private final ProcurementRepository tasks;
    private final EvidenceRepository store;
    private final TraceReconstructor reconstructor;
    private final EvidenceVerifier verifier;

    TraceService(ProcurementRepository tasks, EvidenceRepository store, TraceReconstructor reconstructor, EvidenceVerifier verifier) {
        this.tasks = tasks;
        this.store = store;
        this.reconstructor = reconstructor;
        this.verifier = verifier;
    }

    record PaymentPreview(String productId, String merchantId, String currency, String quantity,
                          String amountMinor, String payee, String upstreamDecision) {}
    record Review(TraceReport report, Assessment historicalAssessment, Decision recordedDecision,
                  boolean authorizationActiveNow, PaymentPreview paymentPreview, String recordedDecisionStatus) {}
    record History(List<Evidence> events, List<Evidence.Edge> dependencies, List<Decision> decisions, ProcurementService.Proposal proposal) {}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    Review review(UUID id, String user) {
        var target = tasks.target(id,user);
        var task = tasks.owned(target.taskId(),user);
        var report = load(task,id,target.eventNo());
        var decision = tasks.decisions(task.id()).stream().filter(d -> d.eventId().equals(id)).findFirst().orElse(null);
        var auth = report.authorization();
        boolean live = auth!=null && report.integrity().trusted() && tasks.active(task.id(),auth.authorizationVersion());
        var assessment = assess(task,report);
        PaymentPreview preview = null;
        if (report.integrity().trusted() && report.current()!=null) {
            var values = report.current().output();
            preview = new PaymentPreview(values.get("productId"),values.get("merchantId"),values.get("currency"),
                    values.get("quantity"),values.get("amountMinor"),values.get("payee"),assessment.decision());
        }
        return new Review(report,assessment,decision,live,preview,decisionStatus(report,decision));
    }

    private String decisionStatus(TraceReport report, Decision decision) {
        var events = store.events(report.taskId(),Long.MAX_VALUE);
        var verdict = events.stream().filter(e -> e.eventType()==Evidence.Kind.VERDICT
                && report.currentEventId().equals(e.parentEventId())).findFirst();
        if (decision==null && verdict.isEmpty()) return "ABSENT";
        if (decision==null || verdict.isEmpty() || !report.integrity().trusted()) return "UNVERIFIED";
        var snapshot = new EvidenceGraph(report.taskId(),events.getLast().id(),events,
                store.edges(report.taskId(),Long.MAX_VALUE));
        return matchesDecision(report.current(),decision,verdict.get(),verifier.verify(snapshot).trusted())
                ? "VERIFIED" : "UNVERIFIED";
    }

    static boolean matchesDecision(Evidence request, Decision decision, Evidence verdict, boolean trusted) {
        if (!trusted || request==null || verdict==null || decision==null) return false;
        var proof = verdict.output();
        return request.action().equals(decision.action()) && request.action().equals(verdict.action())
                && request.id().equals(verdict.parentEventId()) && request.id().equals(decision.eventId())
                && decision.id().toString().equals(proof.get("decisionId"))
                && decision.requestHash()!=null && decision.requestHash().equals(request.requestHash())
                && decision.requestHash().equals(proof.get("requestHash"))
                && decision.decision().equals(proof.get("decision"))
                && decision.reasonCode().equals(proof.get("reason"));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    History history(UUID task, String user) {
        return loadHistory(tasks.owned(task,user));
    }

    History loadHistory(Task owned) {
        var task = owned.id();
        var proposal = owned.status().equals("PENDING_CONFIRMATION") ? ProcurementService.proposal(owned) : null;
        return new History(store.events(task,Long.MAX_VALUE),store.edges(task,Long.MAX_VALUE),tasks.decisions(task),proposal);
    }

    TraceReport load(Task task, UUID id, long boundary) {
        try {
            return reconstructor.reconstruct(task.id(),id,store.events(task.id(),boundary),store.edges(task.id(),boundary));
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException malformed) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,"Malformed evidence");
        }
    }

    Assessment assess(Task task, TraceReport report) {
        if (!report.integrity().trusted() || report.authorization()==null) return Assessment.deny("UNTRUSTED_EVIDENCE");
        var auth = report.authorization();
        if (!task.originalRequest().equals(report.root().output().get("request"))
                || !task.userId().equals(report.root().output().get("user"))) return Assessment.deny("SNAPSHOT_MISMATCH");
        Intent original = Intent.parse(task.originalRequest());
        Intent intent = original;
        Evidence candidate = null;
        if (auth.authorizationVersion()!=1) {
            if (auth.authorizationVersion()!=2 || original.type()!=Intent.Type.UNRESOLVED) {
                return Assessment.deny("INVALID_REPLACEMENT");
            }
            var timeline = report.executionTimeline();
            int index = timeline.indexOf(auth);
            if (index<3) return Assessment.deny("INVALID_REPLACEMENT");
            candidate = timeline.get(index-3);
            var verdict = timeline.get(index-2);
            var revoked = timeline.get(index-1);
            if (candidate.eventType()!=Evidence.Kind.EXEC_REQ || !"CREATE_ORDER".equals(candidate.action())
                    || verdict.eventType()!=Evidence.Kind.VERDICT || !candidate.id().equals(verdict.parentEventId())
                    || !"REQUIRE_APPROVAL".equals(verdict.output().get("decision"))
                    || !candidate.requestHash().equals(verdict.output().get("requestHash"))
                    || revoked.eventType()!=Evidence.Kind.REVOKE || !verdict.id().equals(revoked.parentEventId())) {
                return Assessment.deny("INVALID_REPLACEMENT");
            }
            intent = original.approved(candidate);
        }
        var grant = tasks.grant(task.id(),auth.authorizationVersion());
        if (!grant.id().equals(auth.authorizationId()) || grant.intentVersion()!=grant.version()
                || !tasks.matchesIntent(task.id(),grant.intentVersion(),intent)
                || !Objects.equals(intent.maximumBudget(),grant.maximumBudget())
                || !String.join(",",intent.actions()).equals(grant.actions())
                || !grant.snapshot(intent,candidate).equals(auth.output())) {
            return Assessment.deny("SNAPSHOT_MISMATCH");
        }
        var assessment = Assessment.evaluate(report);
        if (candidate!=null && assessment.decision().equals("ALLOW")) {
            var values = report.current().output();
            for (String field : ParameterLineage.FIELDS) {
                if (!Objects.equals(candidate.output().get(field),values.get(field))) {
                    String reason = "APPROVED_PARAMETERS_CHANGED";
                    var finding = new TraceReport.Finding(reason,report.currentEventId(),
                            field+"="+candidate.output().get(field),field+"="+values.get(field));
                    return new Assessment("DENY",reason,report.currentEventId(),List.of(finding));
                }
            }
        }
        return assessment;
    }
}
