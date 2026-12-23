package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import com.agenttrust.authorization.*;
import com.agenttrust.procurement.*;
import com.agenttrust.task.*;
import java.util.*;

/** Bootstrap only. No agent events may be written by the fixture. */
public record ExternalFixture(
        TaskRepository tasks,
        AuthorizationRepository auth,
        ProcurementDomain domain,
        EvidenceRepository events,
        PlatformKeys keys) {
    public Grant create(String user, String request) {
        var task = tasks.create(user, request, domain.id());
        var intent = domain.intent(request);
        auth.appendIntent(task.id(), 1, intent);
        var grant = auth.authorize(task, 1, intent);
        var chain = new EvidenceChain(events, keys, domain.evidenceProfile(), task.id(), List.of());
        var root = chain.append(
                ROOT,
                "User",
                null,
                null,
                null,
                null,
                UUID.randomUUID(),
                "SUBMIT",
                Map.of("user", user, "request", request, "flow", "external", "rulesVersion", "procurement-rules-6"),
                TRUSTED_PLATFORM,
                List.of());
        chain.append(
                AUTHORIZE,
                "User",
                root,
                grant.id(),
                1,
                null,
                UUID.randomUUID(),
                "CONFIRM",
                domain.authorizationScope(request, intent, grant, null),
                USER_CONFIRMED,
                List.of());
        return grant;
    }
}
