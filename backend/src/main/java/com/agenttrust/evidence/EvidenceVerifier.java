package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.Kind.*;

import java.util.*;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
public final class EvidenceVerifier {
    private final PlatformKeys keys;

    public EvidenceVerifier(PlatformKeys keys) {
        this.keys = keys;
    }

    public record Integrity(
            boolean signatureValid,
            boolean hashDagValid,
            boolean historyValid,
            boolean structuralIntegrity,
            List<String> unverifiedSegments) {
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
        String authorization = null;
        for (var e : graph.nodes.values()) {
            if (e.eventType() == AUTHORIZE) authorization = e.eventHash();
            String signed = e.checkpoint(e.eventHash(), e.historyHash(), authorization, e.keyId(), profile);
            if (!keys.verify(e.keyId(), signed, e.signature())) {
                signatures = false;
                issues.add("SIGNATURE:" + e.id());
            }
        }
        milestone.accept("signature");
        return new Integrity(signatures, hashes, history, graph.errors.isEmpty(), List.copyOf(issues));
    }
}
