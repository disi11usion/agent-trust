package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.agenttrust.contract.*;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class TaskHistory {
    final EvidenceJournal store;
    final UUID task;
    final ExecutionBindings bindings = new ExecutionBindings();
    final String owner;
    final List<Stored> all = new ArrayList<>();
    final Map<UUID, CallResults.Inspection> inspections = new HashMap<>();
    final Map<UUID, Stored> byId = new HashMap<>();
    final Map<Integer, Map<String, String>> catalogs = new TreeMap<>();
    final Map<UUID, Map<String, byte[]>> salts = new HashMap<>();
    Stored authorization, declaration, request, run;
    int version;
    Scope scope;

    TaskHistory(EvidenceJournal store, UUID task, String owner) {
        this.store = store;
        this.task = task;
        this.owner = owner;
    }

    Stored root() {
        return all.getFirst();
    }

    String head() {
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

    List<Stored> current() {
        return all.stream().filter(s -> s.version(version)).toList();
    }

    Stored find(String type, UUID attempt) {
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
    Stored call(Stored result) {
        return find("ACCEPT", result.attempt());
    }

    Stored execution(UUID request) {
        return all.stream()
                .filter(s -> s.type().equals("EXEC_RESULT") && request.equals(id(s.body(), "requestId")))
                .findFirst()
                .orElse(null);
    }

    /** Requests with a trusted conclusion, whether or not a receipt has arrived. */
    Set<UUID> promised(List<Stored> events) {
        var requests = new HashSet<UUID>();
        for (var s : events)
            if (s.type().equals("VERDICT") && str(s.reply(), "value").equals("TRUSTED"))
                requests.add(id(s.body(), "requestId"));
        return requests;
    }

    boolean revoked() {
        return authorization == null
                || current().stream().anyMatch(s -> s.type().equals("REVOKE"))
                || num(authorization.meta(), "expiresAt") <= System.currentTimeMillis();
    }

    boolean ended() {
        return run != null && find("END", id(run.reply(), "mandateId")) != null;
    }

    Contract contract(int v, String agent) {
        return store.registry().approved.get(catalogs.get(v).get(agent));
    }

    Action action(Stored call) {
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
        if (type.equals("VERDICT") && str(out, "value").equals("TRUSTED")) pending++;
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
        var response = answer == null ? "{}".getBytes(UTF_8) : answer.apply(event);
        var e = new Stored(
                event,
                event.hash(),
                EvidenceEvent.head(head(), event.hash(), response),
                signed == null ? null : signed.raw(),
                response,
                signed == null ? null : signed.data(),
                replyKind(type).isEmpty() ? null : platform(store.keys(), replyKind(type), response));
        store.persist(this, e);
        return e;
    }
}
