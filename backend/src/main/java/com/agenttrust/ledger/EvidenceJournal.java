package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.evidence.TraceTiming.measure;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.groupingBy;

import com.agenttrust.evidence.HistoryAnchors;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.persistence.*;
import com.agenttrust.persistence.EventRepository.EventRow;
import com.agenttrust.persistence.TaskRepository.Header;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public record EvidenceJournal(
        TaskRepository tasks,
        EventRepository events,
        AuthorizationRepository grants,
        Registry registry,
        PlatformKeys keys,
        HistoryAnchors anchors,
        com.agenttrust.protocol.ClientKeys clients) {
    public UUID taskForEvent(UUID event) {
        return tasks.taskForEvent(event).orElseThrow(() -> new Denied(404, "EVENT"));
    }

    public TaskHistory load(UUID task, String owner, boolean write) {
        var header = (write
                        ? tasks.lock(task)
                        : measure("lookup", () -> tasks.headers(List.of(task))).stream()
                                .findFirst())
                .orElseThrow(() -> new Denied(404, "TASK"));
        guard(PROFILE.equals(header.domainId()) && (owner == null || owner.equals(header.userId())), 404, "TASK");
        return measure("history", () -> verify(List.of(header)).get(task));
    }

    // Anchor enrollment reads bounded batches inside the same repeatable-read transaction.
    Collection<TaskHistory> inspect(List<UUID> ids) {
        var headers = tasks.headers(ids);
        guard(
                headers.size() == ids.size() && headers.stream().allMatch(t -> PROFILE.equals(t.domainId())),
                404,
                "TASK");
        return verify(headers).values();
    }

    private Map<UUID, TaskHistory> verify(List<Header> headers) {
        var histories = new LinkedHashMap<UUID, TaskHistory>();
        for (var header : headers) histories.put(header.id(), new TaskHistory(this, header.id(), header.userId()));
        var ids = histories.keySet();
        for (var row : measure("load", () -> events.history(ids)))
            replay(histories.get(row.event().taskId()), row);
        for (var header : headers) {
            var h = histories.get(header.id());
            if (h.all.isEmpty()) throw new Denied("MISSING", null);
            if (!(h.head().equals(header.signedHead())
                    && header.originalRequest().equals(str(h.root().meta(), "originalRequest"))
                    && h.owner.equals(str(h.root().meta(), "owner")))) throw new Denied("HEAD", null);
        }
        var contracts = measure("load", () -> grants.contracts(ids)).stream()
                .collect(groupingBy(AuthorizationRepository.ContractRow::taskId));
        for (var salt : measure("load", () -> events.salts(ids)))
            histories
                    .get(salt.taskId())
                    .salts
                    .computeIfAbsent(salt.eventId(), _ -> new TreeMap<>())
                    .put(salt.field(), salt.salt());
        var authorizations = measure("load", () -> grants.grants(ids)).stream()
                .collect(groupingBy(AuthorizationRepository.GrantRow::taskId));
        for (var h : histories.values()) {
            validate(
                    "BINDING",
                    null,
                    () -> new EvidenceAudit(h)
                            .verify(
                                    contracts.getOrDefault(h.task, List.of()),
                                    authorizations.getOrDefault(h.task, List.of())));
            try {
                anchors.check(h.task, h.all.stream().map(Stored::historyHash).toList());
            } catch (IllegalArgumentException | IllegalStateException mismatch) {
                throw new Denied("ANCHOR", null);
            }
        }
        return histories;
    }

    // Only classify malformed evidence. Database and transaction failures must escape the verdict path.
    static void validate(String check, EvidenceEvent event, Runnable action) {
        try {
            action.run();
        } catch (Denied invalid) {
            if (invalid.check != null) throw invalid;
            throw new Denied(check, event);
        } catch (IllegalArgumentException
                | NullPointerException
                | ArithmeticException
                | IndexOutOfBoundsException
                | NoSuchElementException
                | tools.jackson.core.JacksonException invalid) {
            throw new Denied(check, event);
        }
    }

    private void replay(TaskHistory h, EventRow row) {
        var e = row.event();
        if (e.eventNo() != h.all.size() + 1) throw new Denied("MISSING", e);
        validate("ORIGINAL", e, () -> verifyRow(h, row));
    }

    private void verifyRow(TaskHistory h, EventRow row) {
        var e = row.event();
        int i = h.all.size();
        var hash = e.hash();
        byte[] response = row.reply();
        var head = EvidenceEvent.head(h.head(), hash, response);
        if (row.schema() != 4 || !"RECORDED".equals(row.status()) || !hash.equals(row.hash()))
            throw new Denied("DIGEST", e);
        if (!head.equals(row.head())) throw new Denied("HEAD", e);
        if (!keys.verifyHead(row.keyId(), head, row.signature())) throw new Denied("SIGNATURE", e);
        if (e.input().has("clientMessageDigest") && row.clientRaw() == null
                || e.input().has("messageDigest") && row.raw() == null && row.declaration() == null
                || e.eventType().matches("AUTHORIZE|RECONFIRM") && row.envelope() == null)
            throw new Denied("MISSING", e);
        require(row.root().equals(i == 0 ? e.id() : h.all.getFirst().id()));
        var kind = row.kind();
        byte[] raw = row.raw();
        if (e.eventType().equals("DECLARE")) {
            require(raw == null);
            raw = row.declaration();
            kind = "task-declaration";
            require(sha256(raw).equals(row.declared()) && row.revision() == num(e.input(), "version"));
        } else if (raw != null)
            require(Arrays.equals(response, row.response()) && row.messageKey().equals(id(e.input(), "messageKey")));
        JsonNode body = null;
        if (raw != null) {
            require(sha256(raw).equals(str(e.input(), "messageDigest")) && kind.equals(str(e.input(), "kind")));
            var signed = registry.historical(kind, raw, e.at());
            require(signed.actor().equals(e.agentId()) && h.task.equals(id(signed.data(), "taskId")));
            body = signed.data();
        } else require(!e.input().has("messageDigest"));
        String replyKind = replyKind(e.eventType());
        var reply = replyKind.isEmpty() ? null : platform(keys, replyKind, response);
        if (e.eventType().matches("AUTHORIZE|RECONFIRM"))
            require(Arrays.equals(row.envelope(), response)
                    && id(reply, "mandateId").equals(row.permit())
                    && Objects.equals(row.target(), e.eventType().equals("RECONFIRM") ? e.parentEventId() : null));
        var client = row.clientRaw() == null ? null : clients.open(row.clientKind(), row.clientRaw(), true);
        require(client == null || client.messageId().equals(row.clientMessage()));
        h.add(new Stored(e, hash, head, raw, response, body, reply, client));
    }

    Stored append(TaskHistory h, EvidenceEvent event, Signed signed, Function<EvidenceEvent, byte[]> answer) {
        var client = ClientAudit.bind(h, event);
        var response = answer == null ? "{}".getBytes(UTF_8) : answer.apply(event);
        var hash = event.hash();
        var kind = replyKind(event.eventType());
        var s = new Stored(
                event,
                hash,
                EvidenceEvent.head(h.head(), hash, response),
                signed == null ? null : signed.raw(),
                response,
                signed == null ? null : signed.data(),
                kind.isEmpty() ? null : platform(keys, kind, response),
                client);
        events.append(s, h.all.isEmpty() ? s.id() : h.root().id(), keys.keyId, keys.sign(s.historyHash()));
        h.add(s);
        return s;
    }
}
