package com.agenttrust.domain;

import com.agenttrust.task.Task;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    public ActionDomain of(String id) {
        var domain = domains.get(id);
        if (domain == null) throw new IllegalStateException("Unknown domain " + id);
        return domain;
    }

    public ActionDomain of(Task task) {
        return of(task.domainId());
    }
}
