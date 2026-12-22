package com.agenttrust.remote;

import static java.nio.charset.StandardCharsets.US_ASCII;

import com.agenttrust.evidence.*;
import java.security.*;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/** Never sign a reconstructed JSON value. Verify bytes before binding the payload. */
public record Envelope(String payload, String keyId, String signature) {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .withCoercionConfig(
                    LogicalType.Textual,
                    config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    public static byte[] message(String kind, byte[] payload) {
        byte[] prefix = ("AgentTrust/" + kind + "/v1\n").getBytes(US_ASCII);
        byte[] result = Arrays.copyOf(prefix, prefix.length + payload.length);
        System.arraycopy(payload, 0, result, prefix.length, payload.length);
        return result;
    }

    static byte[] issue(Object ticket, PlatformKeys platform) {
        byte[] bytes = JSON.writeValueAsBytes(ticket);
        return JSON.writeValueAsBytes(
                new Envelope(Base64.getEncoder().encodeToString(bytes), platform.keyId, platform.signTicket(bytes)));
    }

    byte[] bytes() {
        return Base64.getDecoder().decode(payload);
    }

    byte[] open(String kind, PublicKey key) {
        try {
            if (key == null || !Canonical.sha256(key.getEncoded()).equals(keyId))
                throw new IllegalArgumentException("Unknown key");
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            var raw = bytes();
            verifier.update(message(kind, raw));
            if (!verifier.verify(Base64.getDecoder().decode(signature)))
                throw new IllegalArgumentException("Bad signature");
            return raw;
        } catch (GeneralSecurityException malformed) {
            throw new IllegalArgumentException(malformed);
        }
    }
}
