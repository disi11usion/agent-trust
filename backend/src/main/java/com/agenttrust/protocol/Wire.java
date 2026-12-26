package com.agenttrust.protocol;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.agenttrust.evidence.PlatformKeys;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class Wire {
    public static final String PROFILE = "agent-trust-60";
    static final VerifiedEnvelopes VERIFIED = new VerifiedEnvelopes(4096);

    public static String str(JsonNode n, String key) {
        require(n.path(key).isString());
        return n.get(key).asString();
    }

    public static String maybe(JsonNode n, String key) {
        return n.hasNonNull(key) ? str(n, key) : null;
    }

    public static UUID id(JsonNode n, String key) {
        var s = str(n, key);
        require(valid("uuid", s));
        var u = UUID.fromString(s);
        require(!u.equals(new UUID(0, 0)));
        return u;
    }

    public static long num(JsonNode n, String key) {
        var v = n.path(key);
        require(v.isIntegralNumber() && v.canConvertToLong());
        return v.asLong();
    }

    public static String encode(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    public static byte[] decode(String data) {
        return Base64.getDecoder().decode(data);
    }

    public record Pair(String key, Object value) {}

    public static Pair kv(String key, Object value) {
        return new Pair(key, value);
    }

    public static ObjectNode obj(Pair... pairs) {
        var n = JSON.createObjectNode();
        for (var p : pairs) n.set(p.key, JSON.valueToTree(p.value));
        return n;
    }

    static Object sorted(JsonNode n) {
        if (n.isObject()) {
            var map = new TreeMap<String, Object>();
            for (String k : n.propertyNames()) map.put(k, sorted(n.get(k)));
            return map;
        }
        if (n.isArray()) return n.valueStream().map(Wire::sorted).toList();
        return n;
    }

    public static String canonical(JsonNode n) {
        return JSON.writeValueAsString(sorted(n));
    }

    public static String hash(String value) {
        return sha256(value.getBytes(UTF_8));
    }

    public static String digest(JsonNode n) {
        return hash(canonical(n));
    }

    public static String requestDigest(JsonNode n) {
        return digest(obj(kv("parameters", n.get("parameters")), kv("inputs", n.get("inputs"))));
    }

    public static Map<String, String> fields(JsonNode n) {
        require(n.isObject() && n.size() <= 32);
        var result = new TreeMap<String, String>();
        for (String k : n.propertyNames()) {
            String v = str(n, k);
            require(k.matches("[A-Za-z][A-Za-z0-9_-]{0,63}") && valid("text", v));
            result.put(k, v);
        }
        return result;
    }

    public static byte[] sign(PlatformKeys keys, String kind, Object value) {
        var bytes = JSON.writeValueAsBytes(value);
        return JSON.writeValueAsBytes(new Envelope(encode(bytes), keys.keyId, keys.signEnvelope(kind, bytes)));
    }

    public static JsonNode platform(PlatformKeys keys, String kind, byte[] raw) {
        return JSON.readTree(VERIFIED.platform(kind, Envelope.JSON.readValue(raw, Envelope.class), keys));
    }

    public static String replyKind(String type) {
        return switch (type) {
            case "ROOT", "REQUEST", "AUTHORIZE", "RECONFIRM" -> "mandate";
            case "SUBGRANT" -> "delegation-credential";
            case "ACCEPT" -> "call-ticket";
            case "RETURN", "EXEC_REQ", "FAILURE" -> "result-receipt";
            case "VERDICT" -> "conclusion";
            case "EXEC_RESULT" -> "execution-ack";
            default -> "";
        };
    }
}
