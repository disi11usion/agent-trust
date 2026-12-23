package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class EvidenceListenerTest {
    @Test
    void listenerDefaultsToExternalExceptDuringOfflineVerification() {
        var contexts = new ApplicationContextRunner()
                .withUserConfiguration(EvidenceListener.class)
                .withBean(
                        IntakeService.class,
                        () -> new IntakeService(null, null, null, null, null, null, null, null, null))
                .withPropertyValues("agenttrust.evidence.port=0");
        contexts.run(c -> assertThat(c).hasSingleBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.verify-only=true")
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.flow=external")
                .run(c -> assertThat(c).hasSingleBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.flow=internal", "agenttrust.evidence.enabled=true")
                .run(c -> assertThat(c).hasSingleBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.flow=external", "agenttrust.evidence.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceListener.class));
    }
}
