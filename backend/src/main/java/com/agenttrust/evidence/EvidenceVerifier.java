package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.VerifiedPrefixes.Proof;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class EvidenceVerifier {
    public enum Mode {
        FULL,
        INCREMENTAL
    }

    private final PlatformKeys keys;
    private final com.agenttrust.remote.AgentProofs agents;
    private final com.agenttrust.remote.IntakeProofs intake;
    private final com.agenttrust.remote.IntakeProofs incrementalIntake;
    private final HistoryAnchors anchors;
    private final Mode mode;
    private final VerifiedPrefixes prefixes = new VerifiedPrefixes();

    public EvidenceVerifier(PlatformKeys keys, HistoryAnchors anchors) {
        this(keys, anchors, Mode.INCREMENTAL);
    }

    public EvidenceVerifier(PlatformKeys keys, HistoryAnchors anchors, Mode mode) {
        this(keys, anchors, mode, null, null);
    }

    @Autowired
    public EvidenceVerifier(
            PlatformKeys keys,
            HistoryAnchors anchors,
            @Value("${agenttrust.verification:INCREMENTAL}") Mode mode,
            com.agenttrust.remote.AgentProofs agents,
            com.agenttrust.remote.IntakeProofs intake) {
        this.intake = intake;
        this.incrementalIntake = intake == null ? null : intake.incrementalReader();
        this.agents = agents;
        this.anchors = anchors;
        this.keys = keys;
        this.mode = mode;
    }

    public record Integrity(
            boolean signatureValid,
            boolean hashDagValid,
            boolean historyValid,
            boolean structuralIntegrity,
            List<String> unverifiedSegments) {
        public boolean anchorViolation() {
            return unverifiedSegments.stream().anyMatch(issue -> issue.startsWith("ANCHOR_"));
        }

        public boolean trusted() {
            return signatureValid && hashDagValid && historyValid && structuralIntegrity;
        }
    }

    /**
     * Verifies hashes, history and signatures. {@code profile} is the domain id the task row names; a checkpoint
     * signed under any other profile fails, so one domain's evidence cannot be replayed as another's.
     */
    public Integrity verify(EvidenceGraph graph, String profile) {
        return verify(graph, profile, _ -> {});
    }

    public Integrity verify(EvidenceGraph graph, String profile, Consumer<String> milestone) {
        return check(graph, profile, milestone, mode);
    }

    /** Independent reference path for audits and differential measurements. Never reads or fills the cache. */
    public Integrity verifyFull(EvidenceGraph graph, String profile) {
        return check(graph, profile, _ -> {}, Mode.FULL);
    }

    private Integrity check(EvidenceGraph graph, String profile, Consumer<String> milestone, Mode selected) {
        var issues = new ArrayList<>(graph.errors);
        boolean signatures = !graph.nodes.isEmpty();
        boolean hashes = signatures
                && graph.edges.size()
                        == graph.incoming.values().stream().mapToInt(List::size).sum();
        boolean history = signatures;
        String previous = null;

        for (var e : graph.nodes.values()) {

            String hash = e.digest(graph.dependencies(e.id()), graph.nodes);
            if (!hash.equals(e.eventHash())) {
                hashes = false;
                issues.add("HASH:" + e.id());
            }
            String prefix = Canonical.hash("history", previous, e.eventHash());
            if (!prefix.equals(e.historyHash())) {
                history = false;
                issues.add("HISTORY:" + e.id());
            }
            previous = e.historyHash();
        }
        milestone.accept("hash");
        // Always rebuild each checkpoint, including its authorization and domain. A rolling history
        // digest alone does not bind the detached signature stored beside each event.
        boolean incremental = selected == Mode.INCREMENTAL;
        var previousProofs = incremental ? prefixes.lookup(graph.taskId) : List.<Proof>of();
        var checked = new ArrayList<Proof>(graph.nodes.size());
        boolean matching = incremental;
        String authorization = null;
        for (var e : graph.nodes.values()) {
            if (e.eventType() == AUTHORIZE) authorization = e.eventHash();
            String signed = e.checkpoint(e.eventHash(), e.historyHash(), authorization, e.keyId(), profile);
            var proof = new Proof(e.keyId(), signed, e.signature());
            int index = checked.size();
            matching = matching
                    && index < previousProofs.size()
                    && previousProofs.get(index).equals(proof);
            checked.add(proof);
            if (!matching && !keys.verify(e.keyId(), signed, e.signature())) {
                signatures = false;
                issues.add("SIGNATURE:" + e.id());
            }
        }
        boolean remote = graph.timeline.stream()
                .anyMatch(e -> e.input().containsKey("roleDigest")
                        || e.input().containsKey("roleTicketDigest")
                        || com.agenttrust.remote.Ticket.remote(e)
                        || e.input().containsKey("envelopeDigest"));
        if (remote && (agents == null || !agents.verify(graph))) {
            signatures = false;
            issues.add("AGENT_PROOF");
        }
        if (!graph.timeline.isEmpty() && graph.timeline.getFirst().schemaVersion() == Evidence.EXTERNAL) {
            var reader = incremental ? incrementalIntake : intake;
            String error = reader == null ? "NO_INTAKE_VERIFIER" : reader.issue(graph);
            if (error != null) {
                signatures = false;
                issues.add("INTAKE_PROOF");
                issues.add(error);
            }
        }
        milestone.accept("signature");
        String issue = anchors.issue(graph);
        if (issue != null) {
            issues.add(issue);
            history = false;
        }
        var result = new Integrity(signatures, hashes, history, graph.errors.isEmpty(), List.copyOf(issues));
        if (incremental && result.trusted() && checked.size() > previousProofs.size())
            prefixes.remember(graph.taskId, checked);
        return result;
    }
}
