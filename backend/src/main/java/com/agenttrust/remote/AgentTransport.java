package com.agenttrust.remote;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Only fixed loopback or private Compose destinations. No redirects, proxies, cookies or application credentials. */
@Component
public final class AgentTransport implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AgentTransport.class);
    private final AgentKeys keys;
    private final HttpClient client;

    public AgentTransport(AgentKeys keys) {
        this.keys = keys;
        client = keys.remote
                ? HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofMillis(300))
                        .proxy(HttpClient.Builder.NO_PROXY)
                        .build()
                : null;
    }

    public byte[] request(String role, UUID attempt, byte[] ticket) {
        int index = AgentKeys.offset(role);
        if (index < 0 || client == null) throw new IllegalStateException("Remote search disabled");
        String base = "http://" + keys.host(role) + ":" + (keys.basePort + index);
        try {
            if (ticket != null) {
                var post = HttpRequest.newBuilder(URI.create(base + "/v1/dispatch"))
                        .timeout(Duration.ofMillis(1100))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(ticket))
                        .build();
                try {
                    var response = send(post);
                    if (response.statusCode() == 200) return response.body();
                    // Busy or timed out: there is no signed envelope to reject. Never repeat the POST.
                    if (response.statusCode() == 429 || response.statusCode() == 408) {
                        log.warn("Agent {} dispatch returned HTTP {}", role, response.statusCode());
                        if ("ComparisonAgent".equals(role) && response.statusCode() == 408) return null;
                    } else if (response.statusCode() / 100 == 4) return new byte[0];
                } catch (HttpTimeoutException timeout) {
                    if ("ComparisonAgent".equals(role)) return null;
                } catch (IOException lost) {
                    /* A dropped response may have been cached by the agent. */
                }
            }
            var get = HttpRequest.newBuilder(URI.create(base + "/v1/attempts/" + attempt))
                    .timeout(Duration.ofMillis(550))
                    .GET()
                    .build();
            var response = send(get);
            return response.statusCode() == 200 ? response.body() : null;
        } catch (IOException missing) {
            return null;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), 16384));
    }

    @Override
    public void close() {
        if (client != null) client.close();
    }
}
