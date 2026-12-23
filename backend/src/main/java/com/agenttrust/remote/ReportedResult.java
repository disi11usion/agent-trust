package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.Registration.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.Evidence.Relation;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import java.util.*;

record ReportedResult(EvidenceGraph graph, IntakeProtocol protocol, IntakeWriter writer) {
    Evidence record(Result result, Evidence start, CallTicket ticket, long now) {
        valid(result.completedAt() >= ticket.issuedAt()
                && result.completedAt() <= now
                && result.completedAt() < ticket.expiresAt());
        var used = resolve(graph, result.used());
        var provided = Envelope.JSON.readValue(start.input().get("provided"), UUID[].class);
        reference(List.of(provided).containsAll(result.used()));
        var data = used.stream().map(e -> new Ref(Relation.DATA, e)).toArray(Ref[]::new);
        var content = result.content();
        valid(content != null && content.values().stream().allMatch(IntakeProtocol::validText));
        if ("59".equals(graph.timeline.getFirst().output().get("intakeVersion"))) {
            reference(List.of(provided).equals(result.used()));
            valid(result.merchantReceipt() == null);
            if (!content.containsKey("error")) return MeetingEvidence.result(writer, start, content, used);
        }
        if (content.keySet().equals(Set.of("error"))) {
            var source = protocol.failureSource(ticket, start, result);
            return writer.step(FAILURE, start, Map.of(), content, source, data);
        }
        valid(result.merchantReceipt() == null || ticket.action().equals("SEARCH"));
        var delivery = new HashMap<String, String>();
        if (content.containsKey("externalText")) {
            boolean payment = "PAY".equals(ticket.action());
            valid("COMPARE".equals(ticket.action())
                    || (Permit.settlement(graph.timeline.getFirst())
                            ? payment
                            : "CREATE_ORDER".equals(ticket.action())));
            content = new HashMap<>(content);
            var text = content.remove("externalText");
            valid(!text.isBlank() && text.length() <= 2048);
            var external = writer.step(
                    INGEST,
                    start,
                    Map.of(),
                    payment ? Map.of("text", text, "payee", content.get("payee")) : Map.of("text", text),
                    EXTERNAL_UNTRUSTED);
            if (payment) {
                delivery.put("payeeSource", external.id().toString());
                data = Arrays.copyOf(data, data.length + 1);
                data[data.length - 1] = new Ref(Relation.DATA, external);
            }
            delivery.put("deliveredInputId", external.id().toString());
        }
        return switch (ticket.action()) {
            case "PLAN" -> {
                valid(content.keySet().equals(Set.of("sources")));
                reference(used.equals(
                        Arrays.stream(provided).map(graph.nodes::get).toList()));
                yield writer.step(DECISION, start, Map.of(), content, AGENT_GENERATED, data);
            }
            case "SEARCH" -> {
                reference(used.size() == 1);
                valid(content.keySet().equals(Set.of("merchantId", "productId", "priceMinor"))
                        && content.get("merchantId").equals(start.input().get("merchantId"))
                        && content.get("productId").equals(start.input().get("productId"))
                        && content.get("priceMinor").matches("[1-9][0-9]{0,16}"));
                protocol.merchant(ticket, start, result, "OK");
                var quote = new HashMap<>(content);
                quote.putAll(
                        Map.of("quantity", "1", "currency", "CNY", "shippingMinor", "4000", "discountMinor", "400"));
                var ingest = writer.step(INGEST, start, Map.of(), quote, TRUSTED_TOOL, data);
                quote.put("amountMinor", Long.toString(Math.addExact(Long.parseLong(content.get("priceMinor")), 3600)));
                quote.put("payee", content.get("merchantId"));
                yield writer.step(RETURN, ingest, Map.of(), quote, DERIVED, new Ref(Relation.DATA, ingest));
            }
            case "COMPARE" -> {
                valid(content.keySet().equals(Set.of("selectedId")));
                String selectedId = content.get("selectedId");
                var selected = used.stream()
                        .filter(q -> q.id().toString().equals(selectedId))
                        .findFirst()
                        .orElseThrow(() -> new Reject(400, "REFERENCE"));
                var refs = new ArrayList<Ref>();
                refs.add(new Ref(Relation.DATA, selected));
                used.forEach(q -> refs.add(new Ref(Relation.DECISION, q)));
                var decision = writer.step(
                        DECISION, start, delivery, selected.output(), AGENT_GENERATED, refs.toArray(Ref[]::new));
                yield writer.step(
                        RETURN, decision, Map.of(), selected.output(), DERIVED, new Ref(Relation.DATA, decision));
            }
            case "CREATE_ORDER", "PAY" -> {
                reference(used.size() == 1);
                var names = new HashSet<>(
                        Set.of("productId", "merchantId", "amountMinor", "currency", "quantity", "payee"));
                if (ticket.action().equals("PAY") && used.getFirst().eventType() == EXEC_RESULT) names.add("orderId");
                valid(content.keySet().equals(names)
                        && content.get("amountMinor").matches("[1-9][0-9]{0,17}"));
                yield writer.step(EXEC_REQ, start, delivery, content, AGENT_GENERATED, data);
            }
            default -> throw new Reject(403, "IDENTITY");
        };
    }
}
