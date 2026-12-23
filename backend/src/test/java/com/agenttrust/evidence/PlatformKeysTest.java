package com.agenttrust.evidence;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PlatformKeysTest {
    @Test
    void ownerIdsKeepTheirStoredLayout() {
        assertEquals(
                "737005d1de6d468862012fcff116183f5597c8dbc080f2404cccbec9a28d97c5",
                Canonical.hash("owner", "a".repeat(64)));
        assertNotEquals(Canonical.hash("owner", "a"), Canonical.hash("own", "era"));
    }

    @Test
    void unknownKeysWrongDomainsAndModifiedProofsFail() throws Exception {
        var keys = new PlatformKeys("ephemeral-test", false);
        var other = new PlatformKeys("ephemeral-test", false);
        String digest = Canonical.hash("authorization", "data"), proof = keys.sign(digest);
        assertTrue(keys.verify(keys.keyId, digest, proof));
        assertFalse(keys.verify(keys.keyId, Canonical.hash("request", "data"), proof));
        assertFalse(keys.verify("unknown", digest, proof));
        assertFalse(other.verify(other.keyId, digest, proof));
        assertFalse(keys.verify(keys.keyId, digest, "bad"));
    }
}
