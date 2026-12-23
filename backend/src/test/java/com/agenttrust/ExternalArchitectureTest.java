package com.agenttrust;

import static org.assertj.core.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ExternalArchitectureTest {
    @Test
    void platformHasNoAgentTransportOrBusinessWriters() throws Exception {
        var root = Path.of("src/main/java/com/agenttrust");
        try (var files = Files.walk(root)) {
            var sources = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(sources).isNotEmpty();
            for (var path : sources) {
                var source = Files.readString(path);
                assertThat(path.getFileName().toString())
                        .isNotIn(
                                "AgentTransport.java",
                                "RoleCalls.java",
                                "TaskWorkflow.java",
                                "ConfirmationRecovery.java",
                                "DispatchRepository.java",
                                "MeetingRound.java",
                                "SearchRound.java",
                                "SearchTransport.java",
                                "RemoteCatalog.java",
                                "CriticalGateway.java",
                                "MockCalendar.java",
                                "MockCatalog.java",
                                "TracedInvocations.java");
                assertThat(source)
                        .as(path.toString())
                        .doesNotContain(
                                "/v1/dispatch",
                                "/v1/runs",
                                "/v1/attempts",
                                "/v1/execute",
                                "\"/v1/calls\"",
                                "/v1/quotes",
                                "/v1/catalog",
                                "signTicket(");
                assertThat(source.toLowerCase(Locale.ROOT))
                        .doesNotContainPattern(
                                "insert\\s+into\\s+(orders|mock_payments|meeting_bookings|tool_dispatches|confirmation_runs)\\b");
                if (path.endsWith("MerchantClient.java") || path.endsWith("ExecutorClient.java")) {
                    assertThat(source).contains(".GET()").doesNotContain(".POST(", ".PUT(", ".DELETE(");
                } else
                    assertThat(source)
                            .as(path.toString())
                            .doesNotContain(
                                    "java.net.http.", "RestClient", "WebClient", "HttpURLConnection", "new Socket(");
            }
        }
    }
}
