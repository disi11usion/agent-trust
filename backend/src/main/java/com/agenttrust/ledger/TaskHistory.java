package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class TaskHistory {
    final EvidenceJournal store;
    final UUID task;
    final ExecutionBindings bindings = new ExecutionBindings();
    final String owner;
    final List<Stored> all = new ArrayList<>();
    final Map<UUID, Delegation> delegations = new LinkedHashMap<>();
    final Map<UUID, Inspection> inspections = new HashMap<>();
    final Map<UUID, Stored> byId = new HashMap<>();
    final Map<String, Contract> frozen = new HashMap<>();
    final Map<Integer, Map<String, String>> catalogs = new TreeMap<>();
    final Map<UUID, Map<String, byte[]>> salts = new HashMap<>();
    Stored authorization, declaration, request, run;
    int version;
    Scope scope;
    com.agenttrust.protocol.ClientKeys.Message command;

    TaskHistory(EvidenceJournal store, UUID task, String owner) {
        this.store = store;
        this.task = task;
        this.owner = owner;
    }

    // Reports can inspect a completed snapshot without access to the journal's write operations.
    public UUID task() {
        return task;
    }

    public String owner() {
        return owner;
    }

    public List<Stored> all() {
        return Collections.unmodifiableList(all);
    }

    public Map<UUID, Stored> byId() {
        return Collections.unmodifiableMap(byId);
    }

    public Map<UUID, Inspection> inspections() {
        return Collections.unmodifiableMap(inspections);
    }

    public String contractDigest(int version, String agent) {
        return catalogs.get(version).get(agent);
    }

    public ExecutionBindings bindings() {
        return bindings;
    }

    public int version() {
        return version;
    }

    public Stored authorization() {
        return authorization;
    }

    public Stored declaration() {
        return declaration;
    }

    public Stored run() {
        return run;
    }

    public Stored root() {
        return all.getFirst();
    }

    public String head() {
        return all.isEmpty() ? PROFILE : all.getLast().historyHash();
    }

    void add(Stored s) {
        all.add(s);
        byId.put(s.id(), s);
        switch (s.type()) {
            case "ROOT", "REQUEST" -> request = s;
            case "DECLARE" -> declaration = s;
            case "AUTHORIZE" -> {
                authorization = s;
                version = s.event().authorizationVersion();
                run = s;
            }
            case "RECONFIRM" -> run = s;
        }
    }

    // A read-only prefix inherits only materials already introduced by earlier events.
    void advance(TaskHistory source, Stored s) {
        add(s);
        if (s.type().equals("SUBGRANT")) delegations.put(s.id(), source.delegations.get(s.id()));
        if (s.type().equals("AUTHORIZE")) {
            var catalog = source.catalogs.get(version);
            catalogs.put(version, catalog);
            for (var digest : catalog.values()) frozen.put(digest, source.frozen.get(digest));
            scope = Scope.read(
                    s.meta().get("grant"),
                    catalog.values().stream().map(frozen::get).toList());
        }
        if (source.inspections.containsKey(s.id())) inspections.put(s.id(), source.inspections.get(s.id()));
    }

    List<Stored> current() {
        return all.stream().filter(s -> s.version(version)).toList();
    }

    public Stored find(String type, UUID attempt) {
        return all.stream()
                .filter(s -> s.type().equals(type) && s.attempt().equals(attempt))
                .findFirst()
                .orElse(null);
    }

    Stored result(UUID attempt) {
        return all.stream()
                .filter(s -> s.attempt().equals(attempt) && s.type().matches("RETURN|EXEC_REQ|FAILURE|EXEC_RESULT"))
                .findFirst()
                .orElse(null);
    }

    /** The registration that a result answers. */
    public Stored call(Stored result) {
        return find("ACCEPT", result.attempt());
    }

    public Stored execution(UUID request) {
        return all.stream()
                .filter(s -> s.type().equals("EXEC_RESULT") && request.equals(id(s.body(), "requestId")))
                .findFirst()
                .orElse(null);
    }

    /** Requests with a trusted conclusion, whether or not a receipt has arrived. */
    Set<UUID> promised(List<Stored> events) {
        var requests = new LinkedHashSet<UUID>();
        for (var s : events)
            if (s.type().equals("VERDICT") && str(s.reply(), "value").equals("TRUSTED"))
                requests.add(id(s.body(), "requestId"));
        return requests;
    }

    String inactiveReason() {
        return inactiveReason(System.currentTimeMillis());
    }

    String inactiveReason(long at) {
        if (authorization == null) return "NOT_AUTHORIZED";
        if (current().stream().anyMatch(s -> s.type().equals("REVOKE"))) return "REVOKED";
        return num(authorization.meta(), "expiresAt") <= at ? "EXPIRED" : null;
    }

    public boolean ended() {
        return run != null && find("END", id(run.reply(), "mandateId")) != null;
    }

    Contract contract(int v, String agent) {
        return frozen.get(catalogs.get(v).get(agent));
    }

    public Action action(Stored call) {
        return contract(call.event().authorizationVersion(), str(call.body(), "callee"))
                .actions()
                .get(call.action());
    }

    Stored append(
            String type,
            String actor,
            String action,
            UUID parent,
            UUID attempt,
            ObjectNode meta,
            JsonNode out,
            Signed signed,
            Function<EvidenceEvent, byte[]> answer) {
        // Keep a position for each late receipt and for revocation, even across a change of grant.
        long pending = promised(all).stream()
                .filter(request -> execution(request) == null)
                .count();
        int reserve = type.equals("REVOKE") ? 0 : 1;
        if (type.equals("EXEC_RESULT")) pending--;
        if (type.equals("VERDICT")
                && str(out, "value").equals("TRUSTED")
                && !promised(all).contains(parent)) pending++;
        guard(all.size() + pending + reserve < 256, 409, "CAPACITY");
        if (signed != null) meta.put("messageDigest", sha256(signed.raw()));
        // Late receipts and decisions still belong to the grant on their ticket.
        int bound = type.matches("EXEC_RESULT|VERDICT")
                ? find("ACCEPT", attempt).event().authorizationVersion()
                : version;
        var event = new EvidenceEvent(
                UUID.randomUUID(),
                task,
                all.size() + 1,
                parent,
                attempt,
                bound == 0 ? null : bound,
                actor,
                type,
                action,
                meta.path("source").asString("SIGNED"),
                meta,
                out,
                System.currentTimeMillis());
        return store.append(this, event, signed, answer);
    }
}
