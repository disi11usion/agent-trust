package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.Kind.*;

import java.util.*;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
public final class EvidenceVerifier {
    private final PlatformKeys keys;
    private final EvidenceProfile profile;

    public EvidenceVerifier(PlatformKeys keys, EvidenceProfile profile) {
        this.keys = keys;
        this.profile = profile;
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

    public Integrity verify(EvidenceGraph graph) {
        return verify(graph, _ -> {});
    }

    public Integrity verify(EvidenceGraph graph, Consumer<String> milestone) {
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
            String signed = e.checkpoint(e.eventHash(), e.historyHash(), authorization, e.keyId(), profile.id());
            if (!keys.verify(e.keyId(), signed, e.signature())) {
                signatures = false;
                issues.add("SIGNATURE:" + e.id());
            }
        }
        milestone.accept("signature");
        return new Integrity(signatures, hashes, history, graph.errors.isEmpty(), List.copyOf(issues));
    }
}
