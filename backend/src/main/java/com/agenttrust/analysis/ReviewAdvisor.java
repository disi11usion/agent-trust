package com.agenttrust.analysis;

import java.util.*;
import java.util.concurrent.*;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

/** Only counts and closed enums cross this boundary. There are no tools, credentials or gateway callbacks. */
@Component
public final class ReviewAdvisor implements AutoCloseable {
    public enum Focus {
        INPUTS,
        LINEAGE,
        FAILURE,
        DECISION
    }

    public enum Status {
        SUGGESTED,
        INVALID,
        TIMEOUT,
        UNAVAILABLE
    }

    public record Facts(boolean failed, int missing, int anomalies, int fields) {
        List<Focus> choices() {
            if (failed) return List.of(Focus.FAILURE, Focus.INPUTS);
            if (missing > 0) return List.of(Focus.INPUTS, Focus.DECISION);
            if (fields > 0) return List.of(Focus.LINEAGE, Focus.DECISION);
            return List.of(Focus.DECISION);
        }
    }

    public record Suggestion(Focus focus, Status status) {}

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();
    private final ChatModel model;
    private final long timeoutMillis;
    private final ExecutorService workers = new ThreadPoolExecutor(
            0,
            4,
            10,
            TimeUnit.SECONDS,
            new SynchronousQueue<>(),
            Thread.ofVirtual().name("review-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());

    public ReviewAdvisor() {
        // Deliberately no provider discovery. Even a configured ChatModel bean cannot enable network calls.
        this(
                prompt -> {
                    var text = prompt.getContents();
                    var focus = text.contains("[FAILURE,")
                            ? Focus.FAILURE
                            : text.contains("[INPUTS,")
                                    ? Focus.INPUTS
                                    : text.contains("[LINEAGE,") ? Focus.LINEAGE : Focus.DECISION;
                    return new ChatResponse(
                            List.of(new Generation(new AssistantMessage("{\"focus\":\"" + focus + "\"}"))));
                },
                1000);
    }

    ReviewAdvisor(ChatModel model, long timeoutMillis) {
        this.model = model;
        this.timeoutMillis = timeoutMillis;
    }

    public Suggestion suggest(Facts facts) {
        var allowed = facts.choices();
        var fallback = allowed.getFirst();
        var prompt = new Prompt(
                "Choose one review focus from " + allowed + ". Return only JSON with one string field focus. " + facts);
        Future<Focus> pending;
        try {
            pending = workers.submit(() -> parse(model.call(prompt), allowed));
        } catch (RejectedExecutionException busy) {
            return new Suggestion(fallback, Status.UNAVAILABLE);
        }
        try {
            var focus = pending.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return focus == null ? new Suggestion(fallback, Status.INVALID) : new Suggestion(focus, Status.SUGGESTED);
        } catch (TimeoutException expired) {
            pending.cancel(true);
            return new Suggestion(fallback, Status.TIMEOUT);
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new CancellationException("Interrupted analysis");
        } catch (ExecutionException failed) {
            return new Suggestion(fallback, Status.UNAVAILABLE);
        }
    }

    private static Focus parse(ChatResponse response, List<Focus> allowed) {
        try {
            if (response.getResults().size() != 1) return null;
            var message = response.getResult().getOutput();
            if (message.hasToolCalls()) return null;
            var raw = message.getText();
            if (raw == null || raw.length() > 128) return null;
            var value = JSON.readTree(raw);
            if (!value.isObject() || value.size() != 1 || !value.path("focus").isString()) return null;
            var focus = Focus.valueOf(value.get("focus").asString());
            return allowed.contains(focus) ? focus : null;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    @Override
    public void close() {
        workers.shutdownNow();
    }
}
