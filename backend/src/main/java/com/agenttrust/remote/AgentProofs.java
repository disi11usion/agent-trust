package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Verify detached wire bytes even on a platform signature cache hit. Never query the network here. */
@Component
public record AgentProofs(PlatformKeys platform, AgentKeys keys, ExchangeRepository store) {
    public Map<UUID, byte[]> issue(List<Evidence> starts, String scenario, boolean probe, long deadline) {
        var tickets = new HashMap<UUID, byte[]>();
        for (var e : starts) {
            var bytes = Envelope.issue(Ticket.from(2, e, deadline, scenario, probe), platform);
            store.issue(e.taskId(), e.attemptId(), bytes);
            tickets.put(e.attemptId(), bytes);
        }
        return Map.copyOf(tickets);
    }

    public record Observation(String error, int price, Map<String, String> proof) {}

    public Map<UUID, Observation> receive(
            List<Evidence> starts, Map<UUID, byte[]> responses, String scenario, boolean probe) {
        var rows = store.load(starts.getFirst().taskId());
        var answers = new HashMap<UUID, Observation>();
        for (var e : starts) {
            var row = rows.get(e.attemptId());
            require(row != null && row.response() == null);
            var envelope = Envelope.JSON.readValue(row.ticket(), Envelope.class);
            var ticket = Ticket.verified(envelope, platform, e, 2);
            require(scenario.equals(ticket.fixture().scenario())
                    && probe == ticket.fixture().probe());
            var raw = responses.get(e.attemptId());
            if (raw != null) store.receive(e.taskId(), e.attemptId(), raw);
            var checked = AgentResult.check(ticket, Canonical.sha256(envelope.bytes()), raw, keys);
            answers.put(e.attemptId(), new Observation(checked.error(), checked.price(), Map.copyOf(checked.proof())));
        }
        return answers;
    }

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
