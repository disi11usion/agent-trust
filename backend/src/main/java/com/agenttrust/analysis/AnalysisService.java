package com.agenttrust.analysis;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.trace.TraceService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AnalysisService {
    private final TraceService traces;
    private final ReviewAdvisor advisor;
    private final AdviceRepository advice;
    private final TransactionTemplate transactions;
    private final boolean verifyOnly;

    public AnalysisService(
            TraceService traces,
            ReviewAdvisor advisor,
            AdviceRepository advice,
            TransactionTemplate transactions,
            @Value("${agenttrust.verify-only:false}") boolean verifyOnly) {
        this.traces = traces;
        this.advisor = advisor;
        this.advice = advice;
        this.transactions = transactions;
        this.verifyOnly = verifyOnly;
    }

    public record Analysis(UUID id, UUID eventId, String snapshot, ReviewAdvisor.Suggestion suggestion) {}

    @Transactional(propagation = Propagation.NEVER)
    public Analysis analyze(UUID event, String user) {
        if (verifyOnly) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Verification only");
        // The repeatable-read review is complete before waiting for a model.
        var review = traces.review(event, user);
        var report = review.report();
        require(report.integrity().trusted()
                && review.execution().fullHistoryVerified()
                && review.execution().gaps().isEmpty());
        var facts = new ReviewAdvisor.Facts(
                report.current().eventType() == Evidence.Kind.FAILURE,
                report.missingEvidence().size(),
                report.anomalies().size(),
                report.parameterLineage().size());
        var suggestion = advisor.suggest(facts);
        // Bind only to the historical prefix, never to a mutable current authorization or ledger status.
        var snapshot = report.evidenceSnapshot();
        var id = transactions.execute(_ -> advice.append(report.taskId(), event, snapshot, suggestion));
        return new Analysis(id, event, snapshot, suggestion);
    }
}
