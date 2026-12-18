package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// Transaction-local writer. Existing events must have been verified before resuming.
public final class EvidenceRecorder {
    private record Slot(int version, String agent, String action) {}

    private final Map<Slot, Integer> occurrences = new HashMap<>();
    private final Map<UUID, String> callKeys = new HashMap<>();
    private final CallJournal journal;
    private final EvidenceRepository store;
    private final PlatformKeys keys;
    private final EvidenceProfile profile;
    private final Map<UUID, Evidence> recorded = new LinkedHashMap<>();
    private final UUID task;
    private final UUID root;
    private Evidence authorization;
    private String history;

    public EvidenceRecorder(
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            EvidenceProfile profile,
            UUID task,
            List<Evidence> verified) {
        // Historical v1 tasks remain readable, never resumed or re-signed.
        if (verified.stream().anyMatch(e -> !task.equals(e.taskId()) || e.schemaVersion() != SCHEMA))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot resume evidence history");
        this.journal = journal;
        this.store = store;
        this.keys = keys;
        this.profile = profile;
        this.task = task;
        this.root = verified.isEmpty() ? UUID.randomUUID() : verified.getFirst().id();
        for (Evidence event : verified) remember(event);
    }

    private void remember(Evidence event) {
        recorded.put(event.id(), event);
        history = event.historyHash();
        if (event.eventType() == AUTHORIZE) authorization = event;
        if (event.eventType() == ACCEPT) {
            var slot = new Slot(event.authorizationVersion(), event.agentId(), event.action());
            int occurrence = occurrences.merge(slot, 1, Integer::sum);
            callKeys.put(
                    event.delegationId(),
                    Canonical.hash(
                            "call-key/v1",
                            profile.id(),
                            task,
                            root,
                            slot.version(),
                            slot.agent(),
                            slot.action(),
                            occurrence));
        }
    }

    public Evidence root(String user, String request) {
        return append(
                ROOT,
                "User",
                null,
                null,
                null,
                null,
                UUID.randomUUID(),
                "SUBMIT",
                Map.of("user", user, "request", request),
                TRUSTED_PLATFORM,
                List.of());
    }

    /** Records the user-confirmed scope of one authorization version. */
    public Evidence authorize(UUID authorizationId, int version, Map<String, String> scope) {
        return append(
                AUTHORIZE,
                "User",
                recorded.get(root),
                authorizationId,
                version,
                null,
                UUID.randomUUID(),
                "CONFIRM",
                scope,
                USER_CONFIRMED,
                List.of());
    }

    public record Ref(Relation kind, Evidence from) {}

    public Evidence accept(String agent, String action, Evidence caller) {
        return accept(agent, action, caller, Map.of());
    }

    public Evidence accept(String agent, String action, Evidence caller, Map<String, String> arguments) {
        boolean permitted =
                List.of(authorization.output().get("actions").split(",")).contains(action);
        if (!permitted
                && !profile.unscopedActions().contains(action)
                && !profile.proposalOnlyActions().contains(action)) {
            throw new IllegalStateException("Action outside authorization");
        }
        String permission = permitted ? action : "";
        UUID delegation = store.delegate(task, authorization.authorizationVersion(), agent, permission);
        var delegated = append(
                DELEGATE,
                agent,
                caller,
                authorization.authorizationId(),
                authorization.authorizationVersion(),
                delegation,
                UUID.randomUUID(),
                action,
                Map.of("issuer", "Runtime", "effective", permission, "delegable", ""),
                TRUSTED_PLATFORM,
                List.of(new Ref(AUTHORIZATION, authorization)));
        return step(ACCEPT, delegated, arguments, Map.of(), TRUSTED_PLATFORM);
    }

    public Evidence step(Kind kind, Evidence parent, Map<String, String> output, Source source, Ref... refs) {
        return step(kind, parent, Map.of(), output, source, refs);
    }

    public Evidence step(
            Kind kind,
            Evidence parent,
            Map<String, String> arguments,
            Map<String, String> output,
            Source source,
            Ref... refs) {
        return append(
                kind,
                parent.agentId(),
                parent,
                parent.authorizationId(),
                parent.authorizationVersion(),
                parent.delegationId(),
                kind == RETRY ? UUID.randomUUID() : parent.attemptId(),
                parent.action(),
                output,
                source,
                List.of(refs),
                arguments);
    }

    public Evidence gateway(Kind kind, Evidence parent, Map<String, String> output) {
        return append(
                kind,
                "Gateway",
                parent,
                authorization.authorizationId(),
                authorization.authorizationVersion(),
                null,
                parent.attemptId(),
                parent.action(),
                output,
                TRUSTED_PLATFORM,
                kind == EXEC_RESULT ? List.of(new Ref(DATA, recorded.get(parent.parentEventId()))) : List.of());
    }

    private Evidence append(
            Kind kind,
            String agent,
            Evidence parent,
            UUID auth,
            Integer version,
            UUID delegation,
            UUID attempt,
            String action,
            Map<String, String> result,
            Source source,
            List<Ref> refs) {
        return append(kind, agent, parent, auth, version, delegation, attempt, action, result, source, refs, Map.of());
    }

    private Evidence append(
            Kind kind,
            String agent,
            Evidence parent,
            UUID auth,
            Integer version,
            UUID delegation,
            UUID attempt,
            String action,
            Map<String, String> result,
            Source source,
            List<Ref> refs,
            Map<String, String> arguments) {
        UUID id = kind == ROOT ? root : UUID.randomUUID();
        var edges = new ArrayList<Edge>();
        if (parent != null) edges.add(new Edge(id, parent.id(), INVOCATION));
        for (Ref ref : refs) edges.add(new Edge(id, ref.from().id(), ref.kind()));
        var input = new HashMap<>(arguments);
        if (parent != null) {
            if (recorded.get(parent.id()) != parent) throw new IllegalArgumentException("Unknown parent");
            input.put("caller", parent.agentId());
            input.put("from", parent.id().toString());
            if (kind == VERDICT) input.put("requestHash", parent.requestHash());
            if (kind == EXEC_RESULT) input.put("decisionId", parent.output().get("decisionId"));
        }
        for (Ref ref : refs) {
            if (recorded.get(ref.from().id()) != ref.from()) throw new IllegalArgumentException("Unknown reference");
        }
        var raw = new Evidence(
                id,
                task,
                root,
                recorded.size() + 1L,
                kind,
                agent,
                parent == null ? null : parent.id(),
                attempt,
                delegation,
                auth,
                version,
                action,
                input,
                result,
                source,
                kind == FAILURE ? "FAILED" : "SUCCESS",
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                SCHEMA,
                null,
                null,
                null,
                null);
        String hash = raw.digest(edges, recorded);
        String next = Canonical.hash("history", history, hash);
        String authHash = kind == AUTHORIZE ? hash : authorization == null ? null : authorization.eventHash();
        String signature = keys.sign(raw.checkpoint(hash, next, authHash, keys.keyId, profile.id()));
        Evidence event = raw.sealed(hash, next, keys.keyId, signature);
        store.append(event, edges);
        remember(event);
        if (kind == ROOT) journal.createdRoot(root);
        if (kind == ACCEPT || kind == RETRY) {
            String callKey = Objects.requireNonNull(callKeys.get(delegation));
            journal.record(CallStart.sign(event, recorded.get(root), profile.id(), callKey, keys));
        }
        return event;
    }
}
