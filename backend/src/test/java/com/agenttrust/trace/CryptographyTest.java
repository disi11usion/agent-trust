package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Canonical;
import com.agenttrust.evidence.PlatformKeys;
import java.util.*;
import org.junit.jupiter.api.Test;

class CryptographyTest {
    @Test
    void unambiguousVersionedEncoding() {
        var reverse = new LinkedHashMap<String, String>();
        reverse.put("b", "2");
        reverse.put("a", "1");
        assertThat(Canonical.hash("event", reverse)).isEqualTo(Canonical.hash("event", new TreeMap<>(reverse)));
        assertThat(Canonical.hash("event", "a", "bc")).isNotEqualTo(Canonical.hash("event", "ab", "c"));
        assertThat(Canonical.hash("event", 1)).isNotEqualTo(Canonical.hash("event", "1"));
        assertThat(Canonical.hash("event", "")).isNotEqualTo(Canonical.hash("event", (Object) null));
        assertThatThrownBy(() -> Canonical.hash("event", 1.0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownKeysWrongDomainsAndModifiedProofsFail() throws Exception {
        var keys = new PlatformKeys("ephemeral-test", false);
        var other = new PlatformKeys("ephemeral-test", false);
        String digest = Canonical.hash("authorization", "data");
        String proof = keys.sign(digest);
        assertThat(keys.verify(keys.keyId, digest, proof)).isTrue();
        assertThat(keys.verify(keys.keyId, Canonical.hash("request", "data"), proof))
                .isFalse();
        assertThat(keys.verify("unknown", digest, proof)).isFalse();
        assertThat(other.verify(other.keyId, digest, proof)).isFalse();
        assertThat(keys.verify(keys.keyId, digest, "bad")).isFalse();
    }
}
