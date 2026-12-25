package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.JSON;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.persistence.ClientRepository;
import com.agenttrust.protocol.ClientKeys.Message;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

@Service
public record ClientProtocol(
        MandateService commands,
        TaskDeclarations declarations,
        ClientRepository originals,
        AgentProtocol errors,
        TransactionTemplate tx) {
    public static final Map<String, String> ROUTES = Map.of(
            "/v1/client/requests",
            "task-request",
            "/v1/client/renewals",
            "mandate-renewal",
            "/v1/client/grants",
            "grant-confirmation",
            "/v1/client/executions",
            "execution-confirmation",
            "/v1/client/revocations",
            "grant-revocation");

    public AgentProtocol.Response receive(String kind, byte[] raw) {
        try {
            var m = commands.journal().clients().open(kind, raw, false);
            var response = tx.execute(_ -> process(m));
            return new AgentProtocol.Response(200, JSON.writeValueAsBytes(response));
        } catch (Denied d) {
            return errors.reject(kind, raw, d.status, d.getMessage());
        } catch (DuplicateKeyException duplicate) {
            return errors.reject(kind, raw, 409, "CONFLICT");
        } catch (IllegalArgumentException | NullPointerException | JacksonException | ArithmeticException invalid) {
            return errors.reject(kind, raw, 400, "CONTRACT_VIOLATION");
        }
    }

    private JsonNode process(Message m) {
        var journal = commands.journal();
        var existing = originals.lockMessage(m.messageId());
        if (existing.isPresent()) {
            var row = existing.get();
            var h = journal.load(row.taskId(), null, true);
            var s = h.byId.get(row.eventId());
            guard(
                    s != null
                            && s.client() != null
                            && Arrays.equals(row.rawBody(), s.client().raw()),
                    422,
                    "UNTRUSTED_EVIDENCE");
            guard(Arrays.equals(m.raw(), row.rawBody()), 409, "CONFLICT");
            return s.type().equals("REVOKE") ? obj() : commands.permit(h, s);
        }
        var n = m.data();
        boolean create = n.path("create").asBoolean(false);
        boolean execution = m.kind().equals("execution-confirmation");
        var task = execution ? journal.taskForEvent(id(n, "requestId")) : id(n, "taskId");
        var h = create ? new TaskHistory(journal, task, m.owner()) : journal.load(task, m.owner(), true);
        if (create) guard(journal.tasks().lock(task).isEmpty(), 409, "CONFLICT");
        guard(Math.abs(System.currentTimeMillis() - num(n, "issuedAt")) <= 60000, 403, "EXPIRED");
        h.command = m;
        return switch (m.kind()) {
            case "task-request", "mandate-renewal" ->
                declarations.request(h, create, n, m.kind().equals("mandate-renewal"));
            case "grant-confirmation" -> commands.confirm(h, n, str(n, "runner"));
            case "execution-confirmation" -> commands.again(h, id(n, "requestId"), n);
            case "grant-revocation" -> {
                commands.cancel(h, Math.toIntExact(num(n, "version")));
                yield obj();
            }
            default -> throw new IllegalArgumentException();
        };
    }
}
