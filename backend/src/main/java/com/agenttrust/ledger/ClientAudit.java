package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.require;
import static com.agenttrust.protocol.ClientKeys.CLIENT;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.ClientKeys.Message;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import tools.jackson.databind.node.ObjectNode;

/** Bind client originals separately from agent envelopes. Supersession is an atomic pair. */
final class ClientAudit {
    static Message bind(TaskHistory h, EvidenceEvent event) {
        var m = h.command;
        if (m == null) return null;
        var meta = (ObjectNode) event.input();
        if (event.eventType().equals("REVOKE") && m.kind().equals("grant-confirmation")) {
            meta.put("supersededBy", m.fingerprint());
            return null;
        }
        meta.put("clientId", CLIENT);
        meta.put("clientKind", m.kind());
        meta.put("clientMessageId", m.messageId().toString());
        meta.put("clientMessageDigest", m.fingerprint());
        return m;
    }

    static void verify(TaskHistory h) {
        boolean signed = false;
        Stored priorRequest = null;
        for (var s : h.all) {
            var meta = s.meta();
            var m = s.client();
            boolean user = s.type().matches("ROOT|REQUEST|AUTHORIZE|RECONFIRM|REVOKE");
            boolean automatic = meta.has("supersededBy");
            if (automatic) {
                require(m == null && s.type().equals("REVOKE"));
                var next = h.all.get(Math.toIntExact(s.event().eventNo()));
                require(next.type().equals("AUTHORIZE")
                        && next.client() != null
                        && str(meta, "supersededBy").equals(next.client().fingerprint())
                        && next.version(s.event().authorizationVersion() + 1));
            }
            if (m == null) {
                require(!meta.has("clientMessageDigest")
                        && !meta.has("clientMessageId")
                        && !meta.has("clientId")
                        && !meta.has("clientKind")
                        && (!user || !signed || automatic));
            } else {
                signed = true;
                require(user
                        && s.agent().equals("USER")
                        && m.owner().equals(h.owner)
                        && str(meta, "clientId").equals(CLIENT)
                        && str(meta, "clientKind").equals(m.kind())
                        && id(meta, "clientMessageId").equals(m.messageId())
                        && str(meta, "clientMessageDigest").equals(m.fingerprint()));
                check(h, s, m, priorRequest);
            }
            if (s.type().matches("ROOT|REQUEST")) priorRequest = s;
        }
    }

    private static void check(TaskHistory h, Stored s, Message m, Stored prior) {
        var n = m.data();
        var meta = s.meta();
        var parent = h.byId.get(s.event().parentEventId());
        if (!m.kind().equals("execution-confirmation")) require(h.task.equals(id(n, "taskId")));
        switch (m.kind()) {
            case "task-request", "mandate-renewal" -> {
                boolean renewal = m.kind().equals("mandate-renewal");
                boolean create = !renewal && n.get("create").asBoolean();
                String actor = str(create ? n : h.root().meta(), "entryAgent");
                String text = str(renewal ? prior.meta() : n, "originalRequest");
                require(s.type().equals(create ? "ROOT" : "REQUEST")
                        && meta.get("renewal").isBoolean()
                        && renewal == meta.get("renewal").asBoolean()
                        && str(meta, "owner").equals(h.owner)
                        && str(meta, "originalRequest").equals(text)
                        && str(s.reply(), "requestText").equals(text)
                        && str(meta, "entryAgent").equals(actor)
                        && str(s.reply(), "audience").equals(actor));
            }
            case "grant-confirmation" ->
                require(s.type().equals("AUTHORIZE")
                        && parent.type().equals("DECLARE")
                        && num(n, "version") == num(parent.body(), "version")
                        && str(n, "declarationDigest").equals(str(meta, "declarationDigest"))
                        && str(n, "runner").equals(str(s.reply(), "audience"))
                        && str(n, "fixture").equals(str(s.reply(), "fixture")));
            case "execution-confirmation" ->
                require(s.type().equals("RECONFIRM")
                        && parent.type().equals("EXEC_REQ")
                        && parent.id().equals(id(n, "requestId"))
                        && parent.eventHash().equals(str(n, "requestHash"))
                        && parent.eventHash().equals(str(meta, "requestHash")));
            case "grant-revocation" ->
                require(s.type().equals("REVOKE") && s.version(Math.toIntExact(num(n, "version"))));
            default -> throw new IllegalArgumentException();
        }
    }
}
