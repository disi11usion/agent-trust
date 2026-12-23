package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation.*;

import com.agenttrust.evidence.EvidenceRecorder.Ref;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Owns a single transaction's ordered history, signature chain and logical call keys. */
final class EvidenceChain {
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

    private final int schema;

    EvidenceChain(
            EvidenceRepository store, PlatformKeys keys, EvidenceProfile profile, UUID task, List<Evidence> verified) {
        this(store, null, keys, profile, task, verified, EXTERNAL);
    }

    EvidenceChain(
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            EvidenceProfile profile,
            UUID task,
            List<Evidence> verified) {
        this(store, Objects.requireNonNull(journal), keys, profile, task, verified, SCHEMA);
    }

    private EvidenceChain(
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            EvidenceProfile profile,
            UUID task,
            List<Evidence> verified,
            int schema) {
        this.schema = schema;
        // Historical v1 tasks remain readable, never resumed or re-signed.
        if (verified.stream().anyMatch(e -> !task.equals(e.taskId()) || e.schemaVersion() != schema))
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
        // Replay ACCEPTs in order to recover stable slots. A RETRY reuses its delegation's slot.
        if (schema == SCHEMA && event.eventType() == ACCEPT) {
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

    Evidence rootEvent() {
        return recorded.get(root);
    }

    Evidence authorization() {
        return authorization;
    }

    Evidence requestFor(Evidence verdict) {
        return recorded.get(verdict.parentEventId());
    }

    boolean known(Evidence caller) {
        return caller != null && recorded.get(caller.id()) == caller;
    }

    RejectedAttempt.Denied reject(String agent, String action, Evidence caller, Map<String, String> args, String code) {
        try {
            journal.record(RejectedAttempt.sign(
                    rootEvent(),
                    profile.id(),
                    known(caller) ? caller : null,
                    authorization,
                    agent,
                    action,
                    args,
                    code,
                    keys));
        } catch (RuntimeException failure) {
            throw new RejectedAttempt.AuditFailure(failure);
        }
        return new RejectedAttempt.Denied(code);
    }

    UUID delegate(String agent, String permission) {
        return store.delegate(task, authorization.authorizationVersion(), agent, permission);
    }

    Evidence append(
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

    Evidence append(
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
                schema,
                null,
                null,
                null,
                null);
        // Bind typed dependencies and the entire preceding history before persisting this event.
        String hash = raw.digest(edges, recorded);
        String next = Canonical.hash("history", history, hash);
        String authHash = kind == AUTHORIZE ? hash : authorization == null ? null : authorization.eventHash();
        String signature = keys.sign(raw.checkpoint(hash, next, authHash, keys.keyId, profile.id()));
        Evidence event = raw.sealed(hash, next, keys.keyId, signature);
        store.append(event, edges);
        remember(event);
        if (schema == EXTERNAL) return event;
        if (kind == ROOT) journal.createdRoot(root);
        // Dispatch cannot proceed until the signed start is durable, even if the workflow later rolls back.
        if (kind == ACCEPT || kind == RETRY) {
            String callKey = Objects.requireNonNull(callKeys.get(delegation));
            journal.record(CallStart.sign(event, recorded.get(root), profile.id(), callKey, keys));
        }
        return event;
    }
}
