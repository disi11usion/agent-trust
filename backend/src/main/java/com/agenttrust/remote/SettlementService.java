package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.SettlementWire.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
record SettlementService(
        SettlementProofs proofs,
        SettlementStore store,
        IntakeStore intake,
        IntakeProtocol protocol,
        EvidenceRepository events,
        EvidenceVerifier verifier,
        com.agenttrust.domain.DomainRegistry domains,
        ConclusionIssuer issuer,
        TransactionTemplate tx) {
    IntakeService.Response receive(String kind, byte[] raw) {
        try {
            if (kind.equals("conclusion-request")) {
                var query = proofs.merchant(kind, raw, Query.class);
                var signer = proofs.signer(raw);
                return tx.execute(_ -> issuer.issue(query, raw, signer));
            }
            var receipt = proofs.merchant(kind, raw, Execution.class);
            return tx.execute(_ -> accept(receipt, raw));
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            return reject(kind, raw, 409, "EXECUTION_CONFLICT");
        } catch (Reject denied) {
            return reject(kind, raw, denied.status, denied.getMessage());
        } catch (IllegalArgumentException | NullPointerException | tools.jackson.core.JacksonException malformed) {
            return reject(kind, raw, 400, "MALFORMED");
        }
    }

    private IntakeService.Response reject(String kind, byte[] raw, int status, String reason) {
        intake.reject(kind, raw, reason);
        return new IntakeService.Response(status, Envelope.JSON.writeValueAsBytes(Map.of("reason", reason)));
    }

    private IntakeService.Response accept(Execution e, byte[] raw) {
        UUID task = e.taskId();
        var domain = domains.of(intake.lock(task));
        var list = events.events(task, Long.MAX_VALUE);
        check(Permit.settlement(list.getFirst()), 403, "FLOW");
        var graph = new EvidenceGraph(task, list.getLast().id(), list, events.edges(task, Long.MAX_VALUE));
        check(verifier.verify(graph, domain.id()).trusted(), 409, "HISTORY");
        var signed = store.verdicts(task).stream()
                .filter(v -> v.eventId() != null
                        && v.requestId().equals(e.requestId())
                        && sha256(v.response()).equals(e.conclusionDigest()))
                .findFirst()
                .orElseThrow(() -> new Reject(403, "NO_CONCLUSION"));
        var c = proofs.platform("conclusion", signed.response(), Conclusion.class);
        var request = graph.nodes.get(e.requestId());
        SettlementProofs.execution(e, c, signed.response(), request);
        check(e.executedAt() <= System.currentTimeMillis(), 403, "FUTURE_EXECUTION");
        for (var prior : store.results(task)) {
            if (prior.requestId().equals(e.requestId())) {
                if (Arrays.equals(raw, prior.receipt())) return new IntakeService.Response(200, prior.response());
                store.conflict(e, raw);
                return reject("execution-receipt", raw, 409, "EXECUTION_CONFLICT");
            }
        }
        boolean revoked = list.stream()
                .anyMatch(v -> v.eventType() == REVOKE && v.authorizationId().equals(e.authorizationId()));
        var verdict = graph.nodes.get(signed.eventId());
        var writer = new IntakeWriter(
                events,
                protocol.platform(),
                domain.evidenceProfile(),
                graph,
                e.attemptId(),
                SettlementProofs.executor(e.action()),
                sha256(raw));
        var result = writer.write(
                EXEC_RESULT,
                SettlementProofs.executor(e.action()),
                verdict,
                null,
                request.action(),
                Map.of(
                        "afterRevocation",
                        Boolean.toString(revoked),
                        "conclusionDigest",
                        e.conclusionDigest(),
                        "ticketDigest",
                        e.ticketDigest(),
                        "requestId",
                        request.id().toString()),
                SettlementProofs.output(e),
                Evidence.Source.TRUSTED_TOOL,
                List.of(new Ref(Evidence.Relation.DATA, request)));
        ExternalBounds.receipt(events, result);
        var response = protocol.sign(
                "execution-ack", new Acknowledgement(task, e.requestId(), e.executionId(), result.id(), sha256(raw)));
        store.save(e, c.conclusionId(), result.id(), raw, response);
        return new IntakeService.Response(200, response);
    }
}
