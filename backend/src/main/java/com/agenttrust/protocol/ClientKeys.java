package com.agenttrust.protocol;

import static com.agenttrust.contract.Contract.require;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.evidence.PlatformKeys;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class ClientKeys {
    public static final String CLIENT = "BusinessApp";
    private final Map<String, PublicKey> keys = new HashMap<>();
    private final Set<String> active = new HashSet<>();

    ClientKeys(PlatformKeys platform, Registry agents, @Value("${agenttrust.client.dir:}") String directory)
            throws Exception {
        if (directory.isBlank()) return;
        var root = Path.of(directory);
        var app = root.resolve(CLIENT);
        require(list(root).equals(List.of(app)));
        for (var group : list(app)) {
            boolean live = group.equals(app.resolve("keys"));
            require(live || group.equals(app.resolve("retired")));
            for (var file : list(group)) {
                var raw = read(file, ".pub");
                var fingerprint = sha256(raw);
                var key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(raw));
                require(Arrays.equals(raw, key.getEncoded())
                        && !platform.trusts(fingerprint)
                        && !agents.pins.containsKey(fingerprint)
                        && keys.put(fingerprint, key) == null);
                if (live) active.add(fingerprint);
            }
        }
        require(!keys.isEmpty());
    }

    public record Message(String kind, byte[] raw, JsonNode data) {
        public UUID messageId() {
            return id(data, "messageId");
        }

        public String owner() {
            return str(data, "subject");
        }

        public String fingerprint() {
            return sha256(raw);
        }
    }

    public Message open(String kind, byte[] raw, boolean historical) {
        require(raw.length <= 32768);
        var env = Envelope.JSON.readValue(raw, Envelope.class);
        var key = keys.get(env.keyId());
        guard(key != null && (historical || active.contains(env.keyId())), 403, "IDENTITY");
        byte[] bytes;
        try {
            bytes = VERIFIED.agent(kind, env, key);
        } catch (IllegalArgumentException invalid) {
            throw new Denied(403, "IDENTITY");
        }
        var n = Envelope.JSON.readTree(bytes);
        String extras = switch (kind) {
            case "task-request" -> "taskId create originalRequest entryAgent";
            case "mandate-renewal" -> "taskId";
            case "grant-confirmation" -> "taskId version declarationDigest runner fixture";
            case "execution-confirmation" -> "requestId requestHash";
            case "grant-revocation" -> "taskId version";
            default -> throw new IllegalArgumentException();
        };
        require(n.isObject()
                && n.propertyNames().equals(Set.of(("clientVersion messageId subject issuedAt " + extras).split(" "))));
        id(n, "messageId");
        id(n, kind.equals("execution-confirmation") ? "requestId" : "taskId");
        require(num(n, "clientVersion") == 1 && str(n, "subject").matches("[0-9a-f]{64}") && num(n, "issuedAt") >= 0);
        if (kind.equals("task-request")) {
            require(n.get("create").isBoolean()
                    && (n.get("create").asBoolean()
                            ? n.get("entryAgent").isString()
                            : n.get("entryAgent").isNull()));
            str(n, "originalRequest");
        }
        if (n.has("version")) require(num(n, "version") > 0);
        if (n.has("runner")) {
            str(n, "runner");
            require(str(n, "fixture").length() <= 64);
            str(n, "declarationDigest");
        }
        if (n.has("requestHash")) str(n, "requestHash");
        return new Message(kind, raw, n);
    }
}
