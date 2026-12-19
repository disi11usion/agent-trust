package com.agenttrust.analysis;

import static com.agenttrust.analysis.ReviewAdvisor.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ReviewAdvisorTest {
    private final Facts facts = new Facts(false, 1, 2, 6);

    private static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ALLOW", "{\"focus\":\"FAILURE\"}", "{\"focus\":\"INPUTS\",\"decision\":\"ALLOW\"}",
                "{\"focus\":\"INPUTS\",\"focus\":\"DECISION\"}", "{\"focus\":0}", "{\"focus\":\"INPUTS\"} {}"
            })
    void rejectsUnexpectedInstructions(String response) {
        try (var advisor = new ReviewAdvisor(_ -> reply(response), 1000)) {
            assertThat(advisor.suggest(facts)).isEqualTo(new Suggestion(Focus.INPUTS, Status.INVALID));
        }
    }

    @Test
    void acceptsOnlyAContextualFocus() {
        try (var advisor = new ReviewAdvisor(
                prompt -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(prompt.getContents()).contains("missing=1", "[INPUTS, DECISION]");
                    return reply("{\"focus\":\"DECISION\"}");
                },
                1000)) {
            assertThat(advisor.suggest(facts)).isEqualTo(new Suggestion(Focus.DECISION, Status.SUGGESTED));
        }
    }

    @Test
    void providerFailureDoesNotRetry() {
        var calls = new AtomicInteger();
        try (var advisor = new ReviewAdvisor(
                _ -> {
                    calls.incrementAndGet();
                    throw new IllegalStateException();
                },
                1000)) {
            assertThat(advisor.suggest(facts)).isEqualTo(new Suggestion(Focus.INPUTS, Status.UNAVAILABLE));
            assertThat(calls.get()).isOne();
        }
    }

    @Test
    void timeoutDoesNotWaitForLateResults() {
        var release = new CountDownLatch(1);
        try (var advisor = new ReviewAdvisor(
                _ -> {
                    try {
                        release.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return reply("{\"focus\":\"DECISION\"}");
                },
                30)) {
            assertThat(advisor.suggest(facts)).isEqualTo(new Suggestion(Focus.INPUTS, Status.TIMEOUT));
        } finally {
            release.countDown();
        }
    }
}
