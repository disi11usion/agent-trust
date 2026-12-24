package com.agenttrust.retention;

import com.agenttrust.persistence.DemoRetentionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("demo")
@EnableScheduling
public class DemoExpiry {
    private static final Logger log = LoggerFactory.getLogger(DemoExpiry.class);
    private final DemoRetentionRepository retention;

    DemoExpiry(
            DemoRetentionRepository retention,
            @Value("${agenttrust.anchors:}") String anchors,
            @Value("${agenttrust.verify-only:false}") boolean verifyOnly) {
        if (!anchors.isBlank() || verifyOnly)
            throw new IllegalStateException("Cannot expire anchored or read-only evidence");
        this.retention = retention;
        retention.requireDemoDatabase();
    }

    @Scheduled(fixedDelay = 60000)
    @Transactional(timeout = 15)
    public void clean() {
        retention.requireDemoDatabase();
        var ids = retention.expired();
        retention.remove(ids);
        if (!ids.isEmpty()) log.info("Expired {} demo tasks", ids.size());
    }
}
