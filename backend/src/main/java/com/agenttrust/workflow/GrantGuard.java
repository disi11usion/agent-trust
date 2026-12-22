package com.agenttrust.workflow;

import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.task.Task;
import java.util.List;
import org.springframework.stereotype.Component;

/** Recompute the signed scope and check liveness after reacquiring the task lock in either domain. */
@Component
public record GrantGuard(AuthorizationRepository grants) {
    public void check(Task task, List<Evidence> events, int version, com.agenttrust.domain.ActionDomain domain) {
        var authorization = events.stream()
                .filter(e -> e.eventType() == Evidence.Kind.AUTHORIZE)
                .toList()
                .getLast();
        var candidate = version == 1 ? null : events.get(events.indexOf(authorization) - 3);
        var id = task.id();
        var intent = candidate == null
                ? domain.intent(task.originalRequest())
                : domain.approvedIntent(task.originalRequest(), candidate).orElseThrow();
        require(authorization.eventType() == Evidence.Kind.AUTHORIZE
                && authorization.authorizationVersion() == version
                && grants.live(id, version));
        var grant = grants.grant(id, version);
        require(grant.id().equals(authorization.authorizationId())
                && grant.intentVersion() == version
                && grants.matchesIntent(id, version, intent)
                && intent.limits().equals(grant.limits())
                && String.join(",", intent.actions()).equals(grant.actions())
                && domain.authorizationScope(task.originalRequest(), intent, grant, candidate)
                        .equals(authorization.output()));
    }
}
