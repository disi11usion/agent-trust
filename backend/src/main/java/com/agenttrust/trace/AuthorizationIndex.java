package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.require;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;

/** Join authenticated records by their signed references, never by the current grant or the nearest time. */
final class AuthorizationIndex {
    final TaskHistory h;
    final Map<Integer, Stored> versions = new LinkedHashMap<>();
    final Map<UUID, Stored> grants = new HashMap<>(), mandates = new HashMap<>(), calls = new HashMap<>();
    final Map<UUID, Stored> revocations = new HashMap<>(), successors = new HashMap<>();
    final Map<UUID, Stored> activated = new HashMap<>(), superseded = new HashMap<>();
    private final Map<String, Stored> declarations = new HashMap<>();

    AuthorizationIndex(TaskHistory h) {
        this.h = h;
        try {
            for (var s : h.all()) {
                require(h.task().equals(s.event().taskId()));
                switch (s.type()) {
                    case "DECLARE" -> declaration(s);
                    case "AUTHORIZE" -> authorize(s);
                    case "RECONFIRM" -> reconfirm(s);
                    case "REVOKE" -> {
                        var grant = parent(s);
                        require(grant == versions.get(s.event().authorizationVersion()));
                        require(revocations.put(grant.id(), s) == null);
                    }
                    case "ACCEPT" -> register(s);
                    case "END" ->
                        require(parent(s) == mandates.get(id(s.body(), "mandateId"))
                                && grants.get(id(s.body(), "authorizationId"))
                                        == versions.get(s.event().authorizationVersion()));
                    case "CONFLICT" ->
                        require(parent(s).type().equals("EXEC_REQ")
                                && parent(s).id().equals(s.attempt()));
                    case "EXEC_REQ", "RETURN", "FAILURE", "ACK", "VERDICT", "EXEC_RESULT" -> {
                        var call = calls.get(s.attempt());
                        require(call != null && s.version(call.event().authorizationVersion()));
                    }
                }
            }
        } catch (RuntimeException invalid) {
            throw new Registry.Denied(422, "UNTRUSTED_EVIDENCE");
        }
    }

    Stored parent(Stored s) {
        var p = h.byId().get(s.event().parentEventId());
        require(p != null && p.event().eventNo() < s.event().eventNo());
        return p;
    }

    private void declaration(Stored s) {
        var request = parent(s);
        var permit = request.reply();
        var d = s.body();
        require(request.type().matches("ROOT|REQUEST")
                && str(permit, "purpose").equals("DECLARE")
                && id(permit, "taskId").equals(h.task())
                && id(permit, "mandateId").equals(id(d, "mandateId"))
                && s.agent().equals(str(permit, "audience"))
                && s.agent().equals(str(request.meta(), "entryAgent"))
                && str(d, "requestDigest").equals(hash(str(request.meta(), "originalRequest")))
                && str(d, "requestDigest").equals(str(permit, "requestDigest"))
                && str(d, "requestDigest").equals(str(request.meta(), "requestDigest"))
                && num(d, "version") == num(permit.get("target"), "version")
                && num(d, "version") == declarations.size() + 1L);
        var previous = maybe(d, "supersedes");
        require(Objects.equals(previous, maybe(permit.get("target"), "supersedes")));
        if (previous != null) {
            var old = declarations.get(previous);
            require(old != null && num(old.body(), "version") + 1 == num(d, "version"));
            superseded.put(old.id(), s);
        } else require(declarations.isEmpty());
        require(declarations.put(sha256(s.raw()), s) == null);
    }

    private void authorize(Stored grant) {
        var d = parent(grant);
        int version = grant.event().authorizationVersion();
        var id = id(grant.meta(), "authorizationId");
        require(declarations.get(str(grant.meta(), "declarationDigest")) == d && activated.put(d.id(), grant) == null);
        require(grant.attempt().equals(id) && grants.put(id, grant) == null && versions.put(version, grant) == null);
        require(str(parent(d).meta(), "entryContract").equals(h.contractDigest(version, d.agent())));
        var prior = versions.get(version - 1);
        if (prior != null) successors.put(prior.id(), grant);
        mandate(grant, grant, "RUN");
    }

    private void mandate(Stored s, Stored grant, String purpose) {
        var permit = s.reply();
        require(str(permit, "purpose").equals(purpose)
                && id(permit, "taskId").equals(h.task())
                && grants.get(id(permit, "authorizationId")) == grant
                && grant.version(Math.toIntExact(num(permit, "authorizationVersion")))
                && s.version(grant.event().authorizationVersion())
                && str(permit, "declarationDigest").equals(str(grant.meta(), "declarationDigest"))
                && str(permit, "requestDigest").equals(str(parent(grant).body(), "requestDigest"))
                && mandates.put(id(permit, "mandateId"), s) == null);
    }

    private void reconfirm(Stored s) {
        var request = parent(s);
        var target = s.reply().get("target");
        require(request.type().equals("EXEC_REQ")
                && request.version(s.event().authorizationVersion())
                && request.id().equals(id(target, "requestId"))
                && request.action().equals(str(target, "action"))
                && request.eventHash().equals(str(target, "requestHash"))
                && request.eventHash().equals(str(s.meta(), "requestHash")));
        mandate(s, versions.get(s.event().authorizationVersion()), "RECONFIRM");
    }

    private void register(Stored call) {
        var ticket = call.reply();
        var run = mandates.get(id(ticket, "mandateId"));
        var start = parent(call);
        var version = call.event().authorizationVersion();
        var grant = versions.get(version);
        require(run != null
                && run.id().equals(com.agenttrust.ledger.Delegation.runId(parent(start)))
                && run.version(version)
                && start.type().matches("DELEGATE|RETRY")
                && start.attempt().equals(call.attempt())
                && start.version(version)
                && Arrays.equals(parent(start).response(), decode(str(call.body(), "mandate")))
                && call.agent().equals(str(parent(start).reply(), "audience"))
                && call.agent().equals(str(ticket, "caller"))
                && str(ticket, "callee").equals(str(call.body(), "callee"))
                && grant != null
                && grants.get(id(ticket, "authorizationId")) == grant
                && num(ticket, "authorizationVersion") == version
                && id(ticket, "taskId").equals(h.task())
                && call.attempt().equals(id(ticket, "attemptId"))
                && call.id().equals(id(ticket, "eventId"))
                && call.eventHash().equals(str(ticket, "eventHash"))
                && str(ticket, "originalDigest").equals(str(run.reply(), "requestDigest"))
                && str(ticket, "requestDigest").equals(requestDigest(call.body()))
                && call.action().equals(str(ticket, "action"))
                && h.action(call) != null);
        if (h.action(call).kind().equals("execute")) {
            var inputs = call.body().path("inputs");
            require(inputs.size() == 1);
            var request = h.byId().get(id(inputs.get(0), "event"));
            require(request != null
                    && request.type().equals("EXEC_REQ")
                    && request.version(version)
                    && request.event().eventNo() < call.event().eventNo()
                    && ticket.path("upstream").size() == 1
                    && request.id()
                            .toString()
                            .equals(ticket.get("upstream").get(0).asString()));
        }
        require(calls.put(call.attempt(), call) == null);
    }

    Stored grant(Stored s) {
        return switch (s.type()) {
            case "ROOT", "REQUEST" -> null;
            case "DECLARE" -> activated.get(s.id());
            // Historical CONFLICT was stamped with the grant current at receipt time.
            case "CONFLICT" -> versions.get(parent(s).event().authorizationVersion());
            default -> versions.get(s.event().authorizationVersion());
        };
    }

    Stored run(Stored call) {
        return mandates.get(id(call.reply(), "mandateId"));
    }

    static UUID ref(Stored s) {
        return s == null ? null : s.id();
    }
}
