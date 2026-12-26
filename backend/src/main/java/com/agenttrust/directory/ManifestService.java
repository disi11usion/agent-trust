package com.agenttrust.directory;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;

import com.agenttrust.contract.*;
import com.agenttrust.persistence.ManifestRepository;
import com.agenttrust.protocol.Registry;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public record ManifestService(Registry registry, ManifestRepository repository, TransactionTemplate tx) {
    public record Agent(
            String agentId,
            String digest,
            long issuedAt,
            long expiresAt,
            List<Integer> protocolVersions,
            int contractVersion,
            String softwareVersion,
            String displayName,
            String description,
            String reporter,
            Map<String, Action> actions) {}

    public Agent decode(byte[] raw) {
        var signed = registry.open("agent-manifest", raw);
        var n = signed.data();
        keys(
                n,
                "manifestVersion agentId protocolVersions contract issuedAt expiresAt softwareVersion displayName description");
        guard(signed.actor().equals(n.path("agentId").asString("")), 403, "IDENTITY");
        require(n.path("manifestVersion").isInt() && n.get("manifestVersion").asInt() == 1);
        var versions = n.path("protocolVersions");
        require(versions.isArray()
                && versions.valueStream().allMatch(JsonNode::isInt)
                && versions.valueStream().anyMatch(v -> v.asInt() == 60));
        for (var key : List.of("issuedAt", "expiresAt"))
            require(n.path(key).isIntegralNumber() && n.get(key).canConvertToLong());
        for (var key : List.of("softwareVersion", "displayName", "description"))
            if (n.has(key))
                require(n.get(key).isString() && valid("text", n.get(key).asString()));
        long start = n.get("issuedAt").asLong(), end = n.get("expiresAt").asLong();
        require(start > 0 && end > start && end - start <= 600000);
        var bytes = Base64.getDecoder().decode(n.get("contract").asString());
        var c = Contract.parse(bytes);
        require(c.agentId().equals(signed.actor()));
        var digest = sha256(bytes);
        guard(registry.approved().containsKey(digest), 403, "CONTRACT_NOT_APPROVED");
        return new Agent(
                c.agentId(),
                digest,
                start,
                end,
                versions.valueStream()
                        .filter(JsonNode::isInt)
                        .map(v -> v.asInt())
                        .toList(),
                Contract.VERSION,
                n.path("softwareVersion").asString(null),
                n.path("displayName").asString(null),
                n.path("description").asString(null),
                c.reporter(),
                c.actions());
    }

    public byte[] receive(byte[] raw) {
        var agent = decode(raw);
        tx.executeWithoutResult(_ -> save(agent, raw));
        return JSON.writeValueAsBytes(Map.of("digest", agent.digest));
    }

    private void save(Agent a, byte[] raw) {
        // Compare the stored time even when the old signing key has rotated.
        var old = repository.lockAndRead(a.agentId);
        if (old.isPresent() && Arrays.equals(old.get().rawBody(), raw)) return;
        long now = System.currentTimeMillis();
        guard(a.issuedAt <= now && now < a.expiresAt, 403, "MANIFEST_EXPIRED");
        guard(old.isEmpty() || a.issuedAt > old.get().issued(), 409, "REPLAY");
        var contract =
                registry.open("agent-manifest", raw).data().get("contract").asString();
        repository.save(a.agentId, a.digest, contract, raw, a.issuedAt, a.expiresAt);
    }

    public Map<String, byte[]> participants(Collection<String> actors) {
        var bodies = new HashMap<String, byte[]>();
        for (var row : repository.participants(actors)) bodies.put(row.agentId(), row.rawBody());
        return bodies;
    }

    public record Snapshot(Map<String, String> catalog, Map<String, String> originals) {}

    public Map<String, String> live() {
        return snapshot().catalog();
    }

    public Snapshot snapshot() {
        var catalog = new TreeMap<String, String>();
        var originals = new TreeMap<String, String>();
        long now = System.currentTimeMillis();
        for (var row : repository.entries()) {
            var agent = current(row);
            if (agent != null && now < agent.expiresAt()) {
                catalog.put(agent.agentId(), agent.digest());
                originals.put(agent.agentId(), Base64.getEncoder().encodeToString(row.rawBody()));
            }
        }
        return new Snapshot(catalog, originals);
    }

    private Agent current(ManifestRepository.Entry row) {
        if (!registry.approved().containsKey(row.digest()) || !registry.signed(row.rawBody())) return null;
        var a = decode(row.rawBody());
        require(a.agentId.equals(row.agentId())
                && row.digest().equals(a.digest)
                && row.digest().equals(sha256(row.contract())));
        return a;
    }

    public List<Agent> agents() {
        return repository.entries().stream()
                .map(this::current)
                .filter(Objects::nonNull)
                .toList();
    }
}
