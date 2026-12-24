package com.agenttrust.protocol;

import com.agenttrust.evidence.PlatformKeys;
import java.security.PublicKey;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

/** Exact positive signature checks only. Re-read and bind every message on every reconstruction. */
final class VerifiedEnvelopes {
    private record Proof(Object authority, String kind, Envelope envelope) {}

    private final int capacity;
    private final LinkedHashMap<Proof, Boolean> recent = new LinkedHashMap<>(64, .75f, true);

    VerifiedEnvelopes(int capacity) {
        this.capacity = capacity;
    }

    byte[] agent(String kind, Envelope envelope, PublicKey key) {
        return open(key, kind, envelope, () -> envelope.open(kind, key));
    }

    byte[] platform(String kind, Envelope envelope, PlatformKeys keys) {
        return open(keys, kind, envelope, () -> {
            var payload = envelope.bytes();
            if (!keys.verifyEnvelope(kind, envelope.keyId(), payload, envelope.signature()))
                throw new IllegalArgumentException();
            return payload;
        });
    }

    private byte[] open(Object authority, String kind, Envelope envelope, Supplier<byte[]> verify) {
        // Bound retained payloads independently of the HTTP request size limit.
        if (capacity == 0 || envelope.payload().length() > 4096) return verify.get();
        var proof = new Proof(authority, kind, envelope);
        boolean hit;
        synchronized (recent) {
            hit = recent.get(proof) != null;
        }
        if (hit) return envelope.bytes();
        // A concurrent miss may repeat verification. Never serialize public-key work on the map.
        var payload = verify.get();
        synchronized (recent) {
            recent.put(proof, true);
            if (recent.size() > capacity) recent.pollFirstEntry();
        }
        return payload;
    }
}
