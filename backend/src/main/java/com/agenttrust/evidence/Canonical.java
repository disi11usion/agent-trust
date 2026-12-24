package com.agenttrust.evidence;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.nio.ByteBuffer;
import java.security.*;
import java.util.HexFormat;

public final class Canonical {
    private Canonical() {}

    /** Length-prefixed fields under a versioned domain. Stored owner ids depend on this exact layout. */
    public static String hash(String domain, String value) {
        byte[] label = ("AgentTrust/1/" + domain).getBytes(US_ASCII);
        byte[] text = value.getBytes(US_ASCII);
        return sha256(ByteBuffer.allocate(15 + label.length + text.length)
                .put((byte) 1)
                .putInt(label.length)
                .put(label)
                .put((byte) 8)
                .putInt(1)
                .put((byte) 1)
                .putInt(text.length)
                .put(text)
                .array());
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
