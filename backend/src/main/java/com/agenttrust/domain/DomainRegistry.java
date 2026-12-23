package com.agenttrust.domain;

import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.task.Task;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Every installed domain, by the id signed into its checkpoints. A task's stored domain id picks the profile its
 * signatures are verified against, so changing that column breaks verification instead of changing the rules.
 */
@Component
public class DomainRegistry {
    private final Map<String, ActionDomain> domains = new HashMap<>();

    public DomainRegistry(List<ActionDomain> installed) {
        for (var domain : installed) {
            if (domains.put(domain.id(), domain) != null)
                throw new IllegalStateException("Duplicate domain " + domain.id());
        }
    }

    public boolean contains(String id) {
        return domains.containsKey(id);
    }

    public ActionDomain of(String id) {
        var domain = domains.get(id);
        if (domain == null) throw new IllegalStateException("Unknown domain " + id);
        return domain;
    }

    public ExecutionCheck reconcile(Task task, EvidenceGraph graph, UUID target, List<Decision> decisions) {
        var foreign = domains.values().stream()
                .filter(d -> !d.id().equals(task.domainId()))
                .flatMap(d -> d.ledger(task.id()).unpaired().stream())
                .sorted()
                .toList();
        return ExecutionCheck.verify(graph, target, decisions, of(task).ledger(task.id()), foreign);
    }

    public ActionDomain of(Task task) {
        return of(task.domainId());
    }
}
