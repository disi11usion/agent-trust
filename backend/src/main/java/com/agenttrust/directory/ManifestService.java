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
        // The stored proof of registration follows a rotated key, or new grants could not be verified.
        var proof = repository.proof(a.digest);
        if (proof.isPresent() && !registry.signed(proof.get())) repository.replaceProof(a.digest, raw);
        repository.save(a.agentId, a.digest, contract, raw, a.issuedAt, a.expiresAt);
    }

    public Map<String, byte[]> participants(Collection<String> actors) {
        var bodies = new HashMap<String, byte[]>();
        for (var row : repository.participants(actors)) bodies.put(row.agentId(), row.rawBody());
        return bodies;
    }

    public Map<String, String> live() {
        var catalog = new TreeMap<String, String>();
        long now = System.currentTimeMillis();
        for (var a : agents()) if (now < a.expiresAt()) catalog.put(a.agentId(), a.digest());
        return catalog;
    }

    public List<Agent> agents() {
        return repository.entries().stream()
                .map(row -> {
                    String digest = row.digest();
                    if (!registry.approved().containsKey(digest)
                            || !registry.signed(row.rawBody())
                            || !registry.signed(row.firstBody())) return null;
                    var a = decode(row.rawBody());
                    require(a.agentId.equals(row.agentId())
                            && digest.equals(a.digest)
                            && digest.equals(sha256(row.contract()))
                            && decode(row.firstBody()).digest.equals(digest));
                    return a;
                })
                .filter(Objects::nonNull)
                .toList();
    }
}
