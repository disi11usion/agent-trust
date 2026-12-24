package com.agenttrust.protocol;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.agenttrust.evidence.PlatformKeys;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class VerifiedEnvelopesTest {
    private static Envelope signed(PlatformKeys keys, int value) {
        byte[] raw = {(byte) value};
        return new Envelope(Base64.getEncoder().encodeToString(raw), keys.keyId, keys.signEnvelope("mandate", raw));
    }

    @Test
    void reuseRequiresExactEnvelopeKindAndTrustRegistry() throws Exception {
        var keys = spy(new PlatformKeys("ephemeral-test", false));
        var other = new PlatformKeys("ephemeral-test", false);
        var cache = new VerifiedEnvelopes(1);
        var first = signed(keys, 1);
        var second = signed(keys, 2);
        cache.platform("mandate", first, keys);
        cache.platform("mandate", first, keys)[0] = 0;
        assertThat(cache.platform("mandate", first, keys)).containsExactly(1);
        verify(keys).verifyEnvelope("mandate", first.keyId(), first.bytes(), first.signature());
        assertThatIllegalArgumentException().isThrownBy(() -> cache.platform("call-ticket", first, keys));
        assertThatIllegalArgumentException().isThrownBy(() -> cache.platform("mandate", first, other));
        for (var bad : java.util.List.of(
                new Envelope(second.payload(), first.keyId(), first.signature()),
                new Envelope(first.payload(), other.keyId, first.signature()),
                new Envelope(first.payload(), first.keyId(), second.signature()))) {
            assertThatIllegalArgumentException().isThrownBy(() -> cache.platform("mandate", bad, keys));
            assertThatIllegalArgumentException().isThrownBy(() -> cache.platform("mandate", bad, keys));
        }
        cache.platform("mandate", second, keys);
        cache.platform("mandate", first, keys);
        verify(keys, times(2)).verifyEnvelope("mandate", first.keyId(), first.bytes(), first.signature());
    }

    @Test
    void pinnedAgentKeyIsRecheckedBeforeReusingBytes() throws Exception {
        var pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var signer = java.security.Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        byte[] raw = {1, 2, 3};
        signer.update(Envelope.message("agent-result", raw));
        var envelope = new Envelope(
                Base64.getEncoder().encodeToString(raw),
                com.agenttrust.evidence.Canonical.sha256(pair.getPublic().getEncoded()),
                Base64.getEncoder().encodeToString(signer.sign()));
        var cache = new VerifiedEnvelopes(2);
        assertThat(cache.agent("agent-result", envelope, pair.getPublic())).isEqualTo(raw);
        assertThatIllegalArgumentException().isThrownBy(() -> cache.agent("call-ack", envelope, pair.getPublic()));
        assertThatIllegalArgumentException().isThrownBy(() -> cache.agent("agent-result", envelope, null));
        var replacement = java.security.KeyPairGenerator.getInstance("Ed25519")
                .generateKeyPair()
                .getPublic();
        assertThatIllegalArgumentException().isThrownBy(() -> cache.agent("agent-result", envelope, replacement));
    }

    @Test
    void zeroCapacityNeverCachesFullChecks() throws Exception {
        var keys = spy(new PlatformKeys("ephemeral-test", false));
        var protocol = new VerifiedEnvelopes(0);
        var envelope = Envelope.JSON.readValue(Wire.sign(keys, "mandate", 7), Envelope.class);
        for (int i = 0; i < 2; i++)
            assertThat(Envelope.JSON.readValue(protocol.platform("mandate", envelope, keys), Integer.class))
                    .isEqualTo(7);
        verify(keys, times(2)).verifyEnvelope("mandate", envelope.keyId(), envelope.bytes(), envelope.signature());
    }
}
