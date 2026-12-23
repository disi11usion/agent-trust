package com.agenttrust.remote;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** Authenticated, bounded, private diagnostics. No redirects, retries or database access. */
@Component
public final class MerchantClient implements AutoCloseable {
    record Call(MerchantReceipt receipt, String receiptDigest, long count) {}

    record Manifest(int version, UUID taskId, UUID nonce, List<Call> calls) {}

    private final AgentKeys keys;

    private record Endpoint(String host, int port, String token, String role) {}

    private final Endpoint merchant;
    private final Endpoint calendar;
    private final HttpClient client;

    MerchantClient(AgentKeys keys, int port, String reader) throws IOException {
        this(keys, port, reader, 19097, "", false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MerchantClient(
            AgentKeys keys,
            @Value("${agenttrust.merchant.port:19084}") int port,
            @Value("${agenttrust.merchant.reader:}") String reader,
            @Value("${agenttrust.calendar.port:19097}") int calendarPort,
            @Value("${agenttrust.calendar.reader:}") String calendarReader,
            @Value("${agenttrust.container.network:false}") boolean container)
            throws IOException {
        this.keys = keys;
        merchant = endpoint(port, reader, "Merchant", container);
        calendar = endpoint(calendarPort, calendarReader, "Calendar", container);
        if (merchant.token() != null
                && calendar.token() != null
                && (port == calendarPort || merchant.token().equals(calendar.token())))
            throw new IllegalArgumentException("Overlapping readers");
        client = merchant.token() == null && calendar.token() == null
                ? null
                : HttpClient.newBuilder()
                        .proxy(HttpClient.Builder.NO_PROXY)
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofMillis(300))
                        .build();
    }

    static String host(boolean container, String role) {
        return switch (role) {
            case "Merchant", "Calendar" -> container ? role.toLowerCase(Locale.ROOT) : "127.0.0.1";
            default -> throw new IllegalArgumentException("Unknown executor");
        };
    }

    private Endpoint endpoint(int port, String file, String role, boolean container) throws IOException {
        String token = file.isBlank() ? null : Files.readString(Path.of(file)).strip();
        if (token != null
                && (!token.matches("[a-f0-9]{64}")
                        || port < 1024
                        || port > 65535
                        || port >= keys.basePort && port < keys.basePort + 3
                        || port >= keys.basePort + 5 && port < keys.basePort + 5 + AgentKeys.WORKERS.size()))
            throw new IllegalArgumentException("Invalid manifest reader configuration");
        return new Endpoint(host(container, role), port, token, role);
    }

    record Inventory(Map<UUID, Call> quotes, Map<UUID, Claim> executions) {}

    record Claim(UUID attemptId, String digest) {}

    Inventory calls(UUID task, boolean meeting) {
        var endpoint = meeting ? calendar : merchant;
        if (endpoint.token() == null || TransactionSynchronizationManager.isActualTransactionActive())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "MERCHANT_UNAVAILABLE");
        var nonce = UUID.randomUUID();
        try {
            var request = HttpRequest.newBuilder(
                            URI.create("http://" + endpoint.host() + ":" + endpoint.port() + "/v1/calls/" + task))
                    .timeout(Duration.ofMillis(1500))
                    .header("Authorization", "Bearer " + endpoint.token())
                    .header("X-Request-Id", nonce.toString())
                    .GET()
                    .build();
            var response = client.send(
                    request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), 262144));
            if (response.statusCode() != 200) throw new IOException("Manifest unavailable");
            return inventory(response.body(), task, nonce, endpoint.role());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "MERCHANT_UNAVAILABLE");
        } catch (IOException | RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MERCHANT_MANIFEST_UNVERIFIED");
        }
    }

    Map<UUID, Call> verified(byte[] bytes, UUID task, UUID nonce) {
        return inventory(bytes, task, nonce, "Merchant").quotes();
    }

    private Inventory inventory(byte[] bytes, UUID task, UUID nonce, String role) {
        var env = Envelope.JSON.readValue(bytes, Envelope.class);
        var raw = env.open("merchant-calls", keys.get(role, env.keyId()));
        var body = Envelope.JSON.readValue(raw, tools.jackson.databind.node.ObjectNode.class);
        var claims = new HashMap<UUID, Claim>();
        if (body.has("executions")) {
            var all = body.remove("executions");
            if (!all.isArray() || all.size() > 4) throw new IllegalArgumentException("Invalid execution list");
            for (var entry : all) {
                byte[] original = Base64.getDecoder().decode(entry.asString());
                var e = Envelope.JSON.readValue(original, Envelope.class);
                var payload = e.open("execution-receipt", keys.get(role, e.keyId()));
                var claim = Envelope.JSON.readValue(payload, SettlementWire.Execution.class);
                if (!task.equals(claim.taskId())
                        || !SettlementProofs.executor(claim.action()).equals(role)
                        || claim.requestId() == null
                        || claim.attemptId() == null
                        || claims.put(
                                        claim.requestId(),
                                        new Claim(
                                                claim.attemptId(), com.agenttrust.evidence.Canonical.sha256(original)))
                                != null) throw new IllegalArgumentException("Invalid execution");
            }
        }
        var manifest = Envelope.JSON.treeToValue(body, Manifest.class);
        if (manifest.version != 1
                || !task.equals(manifest.taskId)
                || !nonce.equals(manifest.nonce)
                || role.equals("Calendar") && !manifest.calls.isEmpty()
                || manifest.calls.size() > 128) throw new IllegalArgumentException("Wrong manifest");
        var result = new LinkedHashMap<UUID, Call>();
        for (var row : manifest.calls) {
            var r = row.receipt;
            if (row.count < 1
                    || r.version() != 1
                    || !task.equals(r.taskId())
                    || r.attemptId() == null
                    || r.issuedAt() <= 0
                    || !AgentKeys.ROLES.contains(r.agentId())
                    || !row.receiptDigest.matches("[0-9a-f]{64}")
                    || !r.ticketDigest().matches("[0-9a-f]{64}")
                    || !r.requestDigest().matches("[0-9a-f]{64}")
                    || !r.responseDigest().matches("[0-9a-f]{64}")
                    || result.put(r.attemptId(), row) != null)
                throw new IllegalArgumentException("Invalid merchant call");
        }
        return new Inventory(result, claims);
    }

    @Override
    public void close() {
        if (client != null) client.close();
    }
}
