package com.agenttrust.protocol;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;

import com.agenttrust.contract.*;
import com.agenttrust.evidence.PlatformKeys;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class Registry {
    record Pin(String agent, PublicKey key) {}

    public record Signed(String actor, JsonNode data, byte[] raw) {}

    final Map<String, Pin> pins = new HashMap<>();
    final Map<String, Contract> approved = new HashMap<>();

    Registry(PlatformKeys platform, @Value("${agenttrust.agents.dir:}") String directory) throws Exception {
        if (directory.isBlank()) return;
        var root = Path.of(directory);
        require(!Files.isSymbolicLink(root));
        for (var agent : list(root)) {
            String name = agent.getFileName().toString();
            require(name.matches("[A-Za-z][A-Za-z0-9_-]{0,63}"));
            for (var key : list(agent.resolve("keys"))) {
                var raw = read(key, ".pub");
                var id = sha256(raw);
                var pk = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(raw));
                require(Arrays.equals(pk.getEncoded(), raw)
                        && !platform.trusts(id)
                        && pins.put(id, new Pin(name, pk)) == null);
            }
            for (var file : list(agent.resolve("contracts"))) {
                var raw = read(file, ".json");
                var c = Contract.parse(raw);
                require(c.agentId().equals(name));
                approved.put(sha256(raw), c);
            }
        }
        compatible(approved.values());
        for (var contract : approved.values())
            for (var action : contract.actions().values()) {
                if (action.executes() != null)
                    require(approved.values().stream()
                            .anyMatch(c -> c.actions().containsKey(action.executes())
                                    && c.actions().get(action.executes()).kind().equals("propose")));
            }
    }

    static List<Path> list(Path dir) throws Exception {
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS));
        try (var stream = Files.list(dir)) {
            var paths = stream.toList();
            for (var p : paths) require(!Files.isSymbolicLink(p));
            return paths;
        }
    }

    static byte[] read(Path file, String ext) throws Exception {
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 16384);
        var raw = Files.readAllBytes(file);
        require(file.getFileName().toString().equals(sha256(raw) + ext));
        return raw;
    }

    public Map<String, Contract> approved() {
        return Collections.unmodifiableMap(approved);
    }

    public Signed open(String kind, byte[] raw) {
        require(raw.length <= (kind.equals("executor-calls") ? 1048576 : 32768));
        var envelope = Envelope.JSON.readValue(raw, Envelope.class);
        var pin = pins.get(envelope.keyId());
        guard(pin != null, 403, "IDENTITY");
        var data = Wire.VERIFIED.agent(kind, envelope, pin.key);
        return new Signed(pin.agent, JSON.readTree(data), raw);
    }

    /** False once the signing key has left the administrator's directory. */
    public boolean signed(byte[] raw) {
        return pins.containsKey(Envelope.JSON.readValue(raw, Envelope.class).keyId());
    }

    public static final class Denied extends RuntimeException {
        public final int status;

        public final String check;
        public final UUID eventId;
        public final Long eventNo;

        public Denied(int status, String reason) {
            this(status, reason, null, null);
        }

        public Denied(String check, EvidenceEvent event) {
            this(422, "UNTRUSTED_EVIDENCE", check, event);
        }

        private Denied(int status, String reason, String check, EvidenceEvent event) {
            super(reason);
            this.status = status;
            this.check = check;
            this.eventId = event == null ? null : event.id();
            this.eventNo = event == null ? null : event.eventNo();
        }
    }

    public static void guard(boolean ok, int status, String reason) {
        if (!ok) throw new Denied(status, reason);
    }
}
