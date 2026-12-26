package com.agenttrust.evidence;

import java.util.LinkedHashMap;
import java.util.function.BooleanSupplier;

/** Remembers successful signature checks over exact bytes. Callers recompute the head on every reconstruction. */
final class VerifiedHeads {
    private record Proof(String keyId, String head, String signature) {}

    private final int capacity;
    private final LinkedHashMap<Proof, Boolean> recent = new LinkedHashMap<>(64, .75f, true);

    VerifiedHeads(int capacity) {
        this.capacity = capacity;
    }

    boolean check(String keyId, String head, String signature, BooleanSupplier verify) {
        var proof = new Proof(keyId, head, signature);
        synchronized (recent) {
            if (recent.get(proof) != null) return true;
        }
        // A concurrent miss may repeat verification. Never hold the lock during public-key work.
        if (!verify.getAsBoolean()) return false;
        synchronized (recent) {
            recent.put(proof, true);
            if (recent.size() > capacity) recent.pollFirstEntry();
        }
        return true;
    }
}
