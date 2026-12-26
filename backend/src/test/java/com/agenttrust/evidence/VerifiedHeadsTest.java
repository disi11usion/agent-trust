package com.agenttrust.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class VerifiedHeadsTest {
    private final AtomicInteger calls = new AtomicInteger();

    private boolean check(VerifiedHeads heads, String key, String head, String signature, boolean valid) {
        return heads.check(key, head, signature, () -> {
            calls.incrementAndGet();
            return valid;
        });
    }

    @Test
    void reuseRequiresTheExactKeyHeadAndSignature() {
        var heads = new VerifiedHeads(8);
        assertThat(check(heads, "k", "h", "s", true)).isTrue();
        assertThat(check(heads, "k", "h", "s", false)).isTrue();
        assertThat(calls).hasValue(1);
        assertThat(check(heads, "x", "h", "s", false)).isFalse();
        assertThat(check(heads, "k", "x", "s", false)).isFalse();
        assertThat(check(heads, "k", "h", "x", false)).isFalse();
        assertThat(calls).hasValue(4);
    }

    @Test
    void failuresAreNeverRememberedAndTheLeastRecentlyUsedEntryIsDropped() {
        var heads = new VerifiedHeads(2);
        assertThat(check(heads, "k", "a", "s", false)).isFalse();
        assertThat(check(heads, "k", "a", "s", true)).isTrue();
        assertThat(calls).hasValue(2);
        check(heads, "k", "b", "s", true);
        check(heads, "k", "a", "s", true);
        check(heads, "k", "c", "s", true);
        assertThat(calls).hasValue(4);
        assertThat(check(heads, "k", "a", "s", false)).isTrue();
        assertThat(check(heads, "k", "b", "s", false)).isFalse();
    }

    @Test
    void aDifferentTrustRegistryMustVerifyTheSameProofAgain() throws Exception {
        var signer = new PlatformKeys("ephemeral-test", false);
        var reader = new PlatformKeys("ephemeral-test", true);
        var head = "a".repeat(64);
        var signature = signer.sign(head);
        assertThat(signer.verifyHead(signer.keyId, head, signature)).isTrue();
        assertThat(reader.verifyHead(signer.keyId, head, signature)).isFalse();
    }

    @Test
    void aSlowVerificationDoesNotBlockAnotherLookup() {
        var heads = new VerifiedHeads(2);
        check(heads, "k", "a", "s", true);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            assertThat(heads.check("k", "b", "s", () -> {
                        var hit = workers.submit(() -> check(heads, "k", "a", "s", false));
                        try {
                            return hit.get(5, TimeUnit.SECONDS);
                        } catch (Exception failure) {
                            throw new AssertionError(failure);
                        }
                    }))
                    .isTrue();
        }
    }
}
