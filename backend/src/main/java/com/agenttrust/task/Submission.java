package com.agenttrust.task;

import com.agenttrust.authorization.*;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class Submission {
    private final TaskRepository tasks;
    private final AuthorizationRepository auth;
    private final DomainRegistry domains;
    private final UserEvidence users;
    private final PlatformKeys keys;

    public Submission(
            TaskRepository tasks,
            AuthorizationRepository auth,
            DomainRegistry domains,
            UserEvidence users,
            PlatformKeys keys) {
        this.tasks = tasks;
        this.auth = auth;
        this.domains = domains;
        this.users = users;
        this.keys = keys;
    }

    @Transactional
    public Proposal submit(String user, String request, String id) {
        keys.requireSigner();
        if (!domains.contains(id)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown domain");
        var intent = domains.of(id).intent(request);
        var task = tasks.create(user, request, id);
        auth.appendIntent(task.id(), 1, intent);
        users.root(task);
        return Proposal.of(task, intent);
    }
}
