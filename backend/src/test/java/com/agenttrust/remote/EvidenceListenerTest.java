package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class EvidenceListenerTest {
    @Test
    void containerClientDestinationsAreFixedAndLocalByDefault() {
        assertThat(EvidenceListener.address(false)).isEqualTo("127.0.0.1");
        assertThat(EvidenceListener.address(true)).isEqualTo("0.0.0.0");
    }

    @Test
    void listenerDefaultsToExternalExceptDuringOfflineVerification() {
        var contexts = new ApplicationContextRunner()
                .withUserConfiguration(EvidenceListener.class)
                .withBean(AgentProtocol.class, () -> org.mockito.Mockito.mock(AgentProtocol.class))
                .withBean(Manifests.class, () -> org.mockito.Mockito.mock(Manifests.class))
                .withPropertyValues("agenttrust.evidence.port=0");
        contexts.run(c -> assertThat(c).hasSingleBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.verify-only=true")
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.evidence.enabled=true")
                .run(c -> assertThat(c).hasSingleBean(EvidenceListener.class));
        contexts.withPropertyValues("agenttrust.evidence.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceListener.class));
    }
}
