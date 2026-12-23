package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.agenttrust.contract.*;
import com.agenttrust.evidence.PlatformKeys;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class Wire {
    static final String PROFILE = "agent-trust-60";
    static final VerifiedEnvelopes VERIFIED = new VerifiedEnvelopes(4096);

    static String str(JsonNode n, String key) {
        require(n.path(key).isString());
        return n.get(key).asString();
    }

    static String maybe(JsonNode n, String key) {
        return n.path(key).asString(null);
    }

    static UUID id(JsonNode n, String key) {
        var s = str(n, key);
        require(valid("uuid", s));
        var u = UUID.fromString(s);
        require(!u.equals(new UUID(0, 0)));
        return u;
    }

    static long num(JsonNode n, String key) {
        var v = n.path(key);
        require(v.isIntegralNumber() && v.canConvertToLong());
        return v.asLong();
    }

    static String encode(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    static byte[] decode(String data) {
        return Base64.getDecoder().decode(data);
    }

    static ObjectNode obj(Object... items) {
        var n = JSON.createObjectNode();
        for (int i = 0; i < items.length; i += 2) n.set((String) items[i], JSON.valueToTree(items[i + 1]));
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

    static String canonical(JsonNode n) {
        return JSON.writeValueAsString(sorted(n));
    }

    static String hash(String value) {
        return sha256(value.getBytes(UTF_8));
    }

    static String digest(JsonNode n) {
        return hash(canonical(n));
    }

    static String requestDigest(JsonNode n) {
        return digest(obj("parameters", n.get("parameters"), "inputs", n.get("inputs")));
    }

    static Map<String, String> fields(JsonNode n) {
        require(n.isObject() && n.size() <= 32);
        var result = new TreeMap<String, String>();
        for (String k : n.propertyNames()) {
            String v = str(n, k);
            require(k.matches("[A-Za-z][A-Za-z0-9_-]{0,63}") && valid("text", v));
            result.put(k, v);
        }
        return result;
    }

    static byte[] sign(PlatformKeys keys, String kind, Object value) {
        var bytes = JSON.writeValueAsBytes(value);
        return JSON.writeValueAsBytes(new Envelope(encode(bytes), keys.keyId, keys.signEnvelope(kind, bytes)));
    }

    static JsonNode platform(PlatformKeys keys, String kind, byte[] raw) {
        return JSON.readTree(VERIFIED.platform(kind, Envelope.JSON.readValue(raw, Envelope.class), keys));
    }

    static String replyKind(String type) {
        return switch (type) {
            case "ROOT", "REQUEST", "AUTHORIZE", "RECONFIRM" -> "mandate";
            case "ACCEPT" -> "call-ticket";
            case "RETURN", "EXEC_REQ", "FAILURE" -> "result-receipt";
            case "VERDICT" -> "conclusion";
            case "EXEC_RESULT" -> "execution-ack";
            default -> "";
        };
    }
}
