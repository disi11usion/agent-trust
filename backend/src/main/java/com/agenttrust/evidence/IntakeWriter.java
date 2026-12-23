package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import com.agenttrust.evidence.EvidenceRecorder.Ref;
import java.util.*;

/** One verified message, one transaction. No dispatch journal or outbound call. */
public final class IntakeWriter {
    private final EvidenceChain chain;
    private final Evidence grant;
    private final UUID attempt;
    private final Map<String, String> proof;

    public IntakeWriter(
            EvidenceRepository store,
            PlatformKeys keys,
            EvidenceProfile profile,
            EvidenceGraph verified,
            UUID attempt,
            String actor,
            String digest) {
        chain = new EvidenceChain(store, keys, profile, verified.taskId, verified.timeline);
        this.grant = chain.authorization();
        this.attempt = attempt;
        proof = Map.of("wireDigest", digest, "signer", actor);
    }

    public Evidence write(
            Kind type,
            String actor,
            Evidence parent,
            UUID delegation,
            String action,
            Map<String, String> input,
            Map<String, String> output,
            Source source,
            List<Ref> refs) {
        var fields = new HashMap<>(input);
        fields.putAll(proof);
        return chain.append(
                type,
                actor,
                parent,
                grant.authorizationId(),
                grant.authorizationVersion(),
                delegation,
                attempt,
                action,
                output,
                source,
                refs,
                fields);
    }

    public Evidence delegate(
            String callee,
            String action,
            Evidence parent,
            List<Evidence> provided,
            boolean permitted,
            Map<String, String> details) {
        // An unscoped role may participate without acquiring a user-granted permission.
        String permission =
                permitted && List.of(grant.output().get("actions").split(",")).contains(action) ? action : "";
        var delegation = chain.delegate(callee, permission);
        var refs = new ArrayList<Ref>();
        refs.add(new Ref(Relation.AUTHORIZATION, grant));
        provided.forEach(e -> refs.add(new Ref(Relation.DATA, e)));
        return write(
                DELEGATE,
                callee,
                parent,
                delegation,
                action,
                details,
                Map.of("issuer", proof.get("signer"), "effective", permission, "delegable", ""),
                TRUSTED_PLATFORM,
                refs);
    }

    public Evidence step(
            Kind type,
            Evidence parent,
            Map<String, String> input,
            Map<String, String> output,
            Source source,
            Ref... refs) {
        return write(
                type,
                parent.agentId(),
                parent,
                parent.delegationId(),
                parent.action(),
                input,
                output,
                source,
                List.of(refs));
    }
}
