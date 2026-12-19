package com.agenttrust.evidence;

import java.util.*;

/** Owned by one verifier with an immutable key registry. No database values can populate it directly. */
final class VerifiedPrefixes {
    record Proof(String keyId, String digest, String signature) {}

    private final LinkedHashMap<UUID, List<Proof>> recent = new LinkedHashMap<>(64, 0.75f, true);

    synchronized List<Proof> lookup(UUID task) {
        return recent.getOrDefault(task, List.of());
    }

    // A concurrent older reader or a historical fallback must not evict a longer proof for the same task.
    synchronized void remember(UUID task, List<Proof> proofs) {
        if (lookup(task).size() >= proofs.size()) return;
        recent.put(task, List.copyOf(proofs));
        if (recent.size() > 64) recent.pollFirstEntry();
    }
}
