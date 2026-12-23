package com.agenttrust.remote;

import com.agenttrust.evidence.HistoryAnchors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A separate public-key process. Only this explicit job may advance anchors, never an HTTP request. */
@Component
@ConditionalOnProperty(name = "agenttrust.publish-anchors", havingValue = "true")
public class AnchorPublisher implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AnchorPublisher.class);
    private final HistoryAnchors anchors;
    private final HistoryWitness witness;
    private final long interval;
    private final boolean enroll;

    public AnchorPublisher(
            HistoryAnchors anchors,
            HistoryWitness witness,
            @Value("${agenttrust.anchor-interval-ms:0}") long interval,
            @Value("${agenttrust.anchor-enroll:false}") boolean enroll,
            @Value("${agenttrust.verify-only:false}") boolean verifyOnly,
            @Value("${spring.datasource.hikari.read-only:false}") boolean readOnly,
            @Value("${spring.flyway.enabled:true}") boolean migrate,
            @Value("${spring.main.web-application-type:servlet}") String web) {
        if (!verifyOnly || !readOnly || migrate || !"none".equalsIgnoreCase(web))
            throw new IllegalArgumentException(
                    "Publisher requires non-web public-key read-only mode without migrations");
        if (interval != 0 && interval < 1000) throw new IllegalArgumentException("Invalid anchor interval");
        this.anchors = anchors;
        this.witness = witness;
        this.interval = interval;
        this.enroll = enroll;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        do {
            // A failure ends this job so that a stale or unverifiable inventory cannot be silently skipped.
            boolean changed = anchors.advance(() -> witness.inspect(enroll));
            log.info("ANCHOR_PUBLISHED changed={}", changed);
            if (interval == 0) return;
            Thread.sleep(interval);
        } while (!Thread.currentThread().isInterrupted());
    }
}
