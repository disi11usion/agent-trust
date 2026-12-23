package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Verify detached wire bytes even on a platform signature cache hit. Never query the network here. */
@Component
public record AgentProofs(PlatformKeys platform, AgentKeys keys, ExchangeRepository store) {
    static boolean merchantRules(Evidence root) {
        return Set.of("procurement-rules-4", "procurement-rules-5")
                .contains(root.output().getOrDefault("rulesVersion", ""));
    }

    public boolean verify(EvidenceGraph graph) {
        try {
            var rows = store.load(graph.taskId);
            if (!RoleWire.verify(graph, rows, platform, keys)) return false;
            boolean merchant = merchantRules(graph.timeline.getFirst());
            var tickets = new HashMap<UUID, Ticket>();
            var digests = new HashMap<UUID, String>();
            for (var e : graph.timeline) {
                if (Ticket.remote(e) && (e.eventType() == ACCEPT || e.eventType() == RETRY)) {
                    var row = rows.get(e.attemptId());
                    if (row == null) return false;
                    var env = Envelope.JSON.readValue(row.ticket(), Envelope.class);
                    tickets.put(e.id(), Ticket.verified(env, platform, e, merchant ? 2 : 1));
                    digests.put(e.id(), Canonical.sha256(env.bytes()));
                }
                if (e.eventType() != INGEST && e.eventType() != FAILURE) continue;
                var ticket = tickets.get(e.parentEventId());
                if (ticket == null) {
                    if (e.input().containsKey("envelopeDigest")) return false;
                    continue;
                }
                byte[] raw = rows.get(e.attemptId()).response();
                var checked = AgentResult.check(ticket, digests.get(e.parentEventId()), raw, keys);
                if (!e.input().entrySet().containsAll(checked.proof().entrySet())) return false;
                if (e.eventType() == FAILURE) {
                    if (checked.error() == null
                            || !checked.error().equals(e.output().get("error"))) return false;
                } else if (checked.error() != null
                        || e.sourceType() != (merchant ? Evidence.Source.TRUSTED_TOOL : Evidence.Source.AGENT_GENERATED)
                        || !Integer.toString(checked.price()).equals(e.output().get("priceMinor"))
                        || !ticket.parameters().merchantId().equals(e.output().get("merchantId"))
                        || !ticket.parameters().productId().equals(e.output().get("productId"))) return false;
            }
            return true;
        } catch (RuntimeException malformed) {
            return false;
        }
    }
}
