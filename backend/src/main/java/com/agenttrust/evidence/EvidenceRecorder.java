package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import java.util.*;

// Transaction-local writer. Existing events must have been verified before resuming.
public final class EvidenceRecorder {
    // Only starts returned by this writer after journal persistence can be consumed.
    private final Set<Evidence> dispatchable = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<UUID> invoked = new HashSet<>();
    private final EvidenceChain chain;
    private final EvidenceProfile profile;

    public EvidenceRecorder(
            EvidenceRepository store,
            CallJournal journal,
            PlatformKeys keys,
            EvidenceProfile profile,
            UUID task,
            List<Evidence> verified) {
        this.profile = profile;
        chain = new EvidenceChain(store, journal, keys, profile, task, verified);
    }

    public Evidence root(String user, String request, String rulesVersion) {
        return chain.append(
                ROOT,
                "User",
                null,
                null,
                null,
                null,
                UUID.randomUUID(),
                "SUBMIT",
                Map.of("user", user, "request", request, "rulesVersion", rulesVersion, "flow", "internal"),
                TRUSTED_PLATFORM,
                List.of());
    }

    /** Records the user-confirmed scope of one authorization version. */
    public Evidence authorize(UUID authorizationId, int version, Map<String, String> scope) {
        return chain.append(
                AUTHORIZE,
                "User",
                chain.rootEvent(),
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
        return admit(agent, action, caller, arguments, false);
    }

    public Evidence acceptTool(String agent, String action, Evidence caller, Map<String, String> args) {
        var start = admit(agent, action, caller, args, true);
        dispatchable.add(start);
        return start;
    }

    private Evidence admit(String agent, String action, Evidence caller, Map<String, String> arguments, boolean tool) {
        var authorization = chain.authorization();
        if (!chain.known(caller) || authorization == null)
            throw chain.reject(agent, action, caller, arguments, "INVALID_INVOCATION_CONTEXT");
        if (!authorization.authorizationId().equals(caller.authorizationId())
                || !Set.of(AUTHORIZE, Kind.DECISION, REPLAN, RETURN, EXEC_RESULT)
                        .contains(caller.eventType()))
            throw chain.reject(agent, action, caller, arguments, "INVALID_DELEGATION");
        if (agent == null
                || action == null
                || action.isBlank()
                || !action.equals(profile.roleAction().apply(agent)))
            throw chain.reject(agent, action, caller, arguments, "ROLE_ACTION_MISMATCH");
        boolean permitted =
                List.of(authorization.output().get("actions").split(",")).contains(action);
        if (!permitted
                && !profile.unscopedActions().contains(action)
                && !profile.proposalOnlyActions().contains(action)) {
            throw chain.reject(agent, action, caller, arguments, "ACTION_OUTSIDE_AUTHORIZATION");
        }
        if (tool) {
            if (!profile.toolScope().permits(agent, action, arguments, authorization.output()))
                throw chain.reject(agent, action, caller, arguments, "INVALID_DELEGATION");
            arguments = new HashMap<>(arguments);
            arguments.put("requestDigest", ToolScope.digest(action, arguments));
        }
        String permission = permitted ? action : "";
        UUID delegation = chain.delegate(agent, permission);
        var delegated = chain.append(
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
        return chain.append(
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

    // Only a successful PENDING -> failed transition restores retry eligibility, never dispatch authority.
    void failedDispatch(Evidence start) {
        if (!chain.known(start) || !invoked.add(start.id())) throw new IllegalStateException("Invalid dispatch");
    }

    public Evidence retryTool(Evidence start, Evidence failure) {
        if (!chain.known(start)
                || !chain.known(failure)
                || start.eventType() != ACCEPT
                || failure.eventType() != FAILURE
                || !start.id().equals(failure.parentEventId())
                || !("TIMEOUT".equals(failure.output().get("error"))
                        || Set.of("SEARCH", "LOOKUP").contains(start.action())
                                && "RESULT_UNKNOWN".equals(failure.output().get("error")))
                || !invoked.remove(start.id())) throw new IllegalArgumentException("Invalid retry");
        var args = new HashMap<>(start.input());
        args.put("call", start.id().toString());
        var retry = step(RETRY, failure, args, Map.of(), TRUSTED_PLATFORM, new Ref(RETRY_OF, failure));
        dispatchable.add(retry);
        return retry;
    }

    public void claimTool(Evidence start, AgentTraceContext context, String name, Map<String, String> parameters) {
        context.requireMatch(start);
        var grant = chain.authorization();
        var input = start.input();
        var scope = profile.toolScope();
        if (!dispatchable.remove(start)
                || !start.authorizationId().equals(grant.authorizationId())
                || !name.equals(scope.name())
                || !scope.permits(start.agentId(), start.action(), input, grant.output())
                || !input.entrySet().containsAll(parameters.entrySet())
                || !parameters.containsKey(scope.subject())
                || !parameters.keySet().containsAll(scope.boundFields())
                || !ToolScope.digest(start.action(), input).equals(input.get("requestDigest")))
            throw new IllegalStateException("Invalid or consumed tool start");
        invoked.add(start.id());
    }

    public Evidence gateway(Kind kind, Evidence parent, Map<String, String> output) {
        var authorization = chain.authorization();
        return chain.append(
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
                kind == EXEC_RESULT ? List.of(new Ref(DATA, chain.requestFor(parent))) : List.of());
    }
}
