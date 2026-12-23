package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Canonical;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class LegacyEvidenceIntegrationTest extends EvidenceTestSupport {
    @Autowired
    EvidenceRepository evidence;

    @Autowired
    TaskRepository tasks;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    CallJournal journal;

    @Autowired
    PlatformKeys keys;

    @Autowired
    EvidenceVerifier verifier;

    @Test
    void legacyReplanDoesNotInferTriggerFromAdjacency() {
        var task = service.submit(user, PURCHASE).task();
        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
        var writer = new EvidenceRecorder(
                evidence, journal, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
        var auth = writer.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
        var plan = writer.step(
                Evidence.Kind.DECISION,
                writer.accept("PlannerAgent", "PLAN", auth),
                Map.of("sources", "A,B,C"),
                Evidence.Source.AGENT_GENERATED);
        writer.step(
                Evidence.Kind.FAILURE,
                writer.accept("SearchAgent-A", "SEARCH", plan),
                Map.of("error", "NO_STOCK"),
                Evidence.Source.TRUSTED_TOOL);
        var replan = writer.step(
                Evidence.Kind.REPLAN,
                plan,
                Map.of("sources", "A,B,C", "reason", "NO_STOCK"),
                Evidence.Source.TRUSTED_PLATFORM,
                new EvidenceRecorder.Ref(Evidence.Relation.REPLAN_OF, plan));
        var graph = new EvidenceGraph(
                task.id(),
                replan.id(),
                evidence.events(task.id(), Long.MAX_VALUE),
                evidence.edges(task.id(), Long.MAX_VALUE));
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isTrue();
        graph.trace(replan.id());
        var missing = new ArrayList<String>();
        procurement.checkEvidence(graph, auth, missing, new ArrayList<>());
        assertThat(missing).contains("VALID_REPLAN_TRIGGER");
        assertThat(graph.ancestors)
                .doesNotContain(graph.timeline.get(graph.timeline.size() - 2).id());
    }

    @Test
    void originalSchemaStillRoundTripsWithoutSigningOnRead() {
        var task = tasks.create(user, PURCHASE, ProcurementDomain.ID);
        authorizations.appendIntent(task.id(), 1, procurement.intent(PURCHASE));
        var id = UUID.randomUUID();
        var root = new Evidence(
                id,
                task.id(),
                id,
                1,
                Evidence.Kind.ROOT,
                "User",
                null,
                UUID.randomUUID(),
                null,
                null,
                null,
                "SUBMIT",
                Map.of(),
                Map.of("user", user, "request", PURCHASE),
                Evidence.Source.TRUSTED_PLATFORM,
                "SUCCESS",
                java.time.Instant.parse("2026-12-16T00:00:00Z"),
                1,
                null,
                null,
                null,
                null);
        var hash = root.digest(List.of(), Map.of());
        var prefix = Canonical.hash("history", null, hash);
        var signed = root.sealed(
                hash,
                prefix,
                keys.keyId,
                keys.sign(root.checkpoint(hash, prefix, null, keys.keyId, ProcurementDomain.ID)));
        evidence.append(signed, List.of());
        var old = evidence.events(task.id(), 1);
        assertThat(old).containsExactly(signed);
        assertThat(verifier.verify(new EvidenceGraph(task.id(), id, old, List.of()), ProcurementDomain.ID)
                        .trusted())
                .isTrue();
        assertThatThrownBy(() ->
                        new EvidenceRecorder(evidence, journal, keys, procurement.evidenceProfile(), task.id(), old))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(evidence.events(task.id(), Long.MAX_VALUE)).containsExactly(signed);
    }
}
