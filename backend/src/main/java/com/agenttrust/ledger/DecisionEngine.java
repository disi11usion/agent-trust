package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

/** Built-in predicates only. The enum order is both the executed order and the signed policy. */
record DecisionEngine(TaskHistory h, Stored request, Stored executor, long at) {
    enum Rule {
        VERSION("request grant equals active version", "SUPERSEDED"),
        ACTIVE("no revocation and evaluation time before expiry", null),
        RUN("open run and matching ticket mandate", "ENDED"),
        CONFLICT("no conflicting execution report", "EXECUTION_CONFLICT"),
        BINDING("current confirmation, exact action, fields and empty parameters", "PARAMETER_DRIFT"),
        ACTION("proposal action allowed by root", "NOT_AUTHORIZED"),
        DRIFT("no registration or result drift along used inputs", "PARAMETER_DRIFT"),
        UPSTREAM("executor and used calls declare inputs", "UNDECLARED_UPSTREAM"),
        DELEGATION(
                "active subgrants narrow proposal and execution predicates, confirmation and shared caps",
                "DELEGATION_LIMIT"),
        LIMIT("proposal satisfies all effective single-operation predicates", "LIMIT_EXCEEDED"),
        CAP("distinct other trusted requests per action below each shared cap", "EXECUTION_LIMIT"),
        FIELDS("all required field sources resolved", "INCOMPLETE"),
        TRANSFERS("required cross-event fields forwarded", "INCOMPLETE"),
        INPUT_PROOF("frozen contract requires full matching input evidence for used calls and executor", "INCOMPLETE"),
        RECEIPTS("no other outstanding trusted promise", "INCOMPLETE"),
        CALLS("non-executors matched or silence explained by used retry", "INCOMPLETE"),
        CONFIRM("required confirmation live and bound to request id and hash", "CONFIRMATION_REQUIRED"),
        VERIFIED("all applicable checks passed", "VERIFIED");
        final String definition, code;

        Rule(String definition, String code) {
            this.definition = definition;
            this.code = code;
        }
    }

    Evaluation.Decision evaluate() {
        return evaluate(false);
    }

    Evaluation.Decision evaluate(boolean legacy) {
        var delegated = new DelegatedLimits(h, request, executor);
        var checks = new ArrayList<String>();
        var skipped = new ArrayList<String>();
        var refs = new LinkedHashSet<UUID>();
        var blocks = new LinkedHashSet<UUID>();
        refs.add(request.id());
        if (executor != null) refs.add(executor.id());
        if (h.authorization != null) refs.add(h.authorization.id());
        if (h.run != null) refs.add(h.run.id());
        List<Stored> path = List.of();
        Set<UUID> others = Set.of();
        Rule match = null;
        String reason = null;
        for (var rule : Rule.values()) {
            if (legacy && (rule == Rule.DELEGATION || rule == Rule.INPUT_PROOF)) continue;
            if (match != null || executor == null && (rule == Rule.RUN || rule == Rule.BINDING)) {
                skipped.add(rule.name());
                continue;
            }
            checks.add(rule.name());
            switch (rule) {
                case VERSION -> {
                    if (!request.version(h.version)) blocks.add(request.id());
                }
                case ACTIVE -> {
                    reason = h.inactiveReason(at);
                    if (reason != null) {
                        for (var s : h.current()) if (s.type().equals("REVOKE")) blocks.add(s.id());
                        if (blocks.isEmpty()) blocks.add(h.authorization == null ? request.id() : h.authorization.id());
                    }
                }
                case RUN -> {
                    var end = h.find("END", id(h.run.reply(), "mandateId"));
                    if (end != null) blocks.add(end.id());
                    if (!id(executor.reply(), "mandateId").equals(id(h.run.reply(), "mandateId")))
                        blocks.add(executor.id());
                }
                case CONFLICT -> {
                    var conflict = h.find("CONFLICT", request.id());
                    if (conflict != null) blocks.add(conflict.id());
                }
                case BINDING -> {
                    if (mismatched()) blocks.add(executor.id());
                }
                case ACTION -> {
                    if (!h.scope.actions().contains(request.action())) blocks.add(h.authorization.id());
                }
                case DRIFT -> {
                    path = Evaluation.path(h, request);
                    for (var result : path) {
                        var call = h.call(result);
                        refs.add(call.id());
                        refs.add(result.id());
                        if (!call.meta().get("drift").isEmpty()) blocks.add(call.id());
                        if (finding(result, "PARAMETER_DRIFT")) blocks.add(result.id());
                    }
                }
                case UPSTREAM -> {
                    if (executor != null && undeclared(executor)) blocks.add(executor.id());
                    for (var result : path)
                        if (undeclared(h.call(result)))
                            blocks.add(h.call(result).id());
                }
                case DELEGATION -> {
                    for (var d : delegated.path()) {
                        refs.add(d.event().id());
                        if (at >= num(d.event().body(), "expiresAt")
                                || !d.scope().actions().contains(request.action())
                                || !d.scope().allows(h.action(h.call(request)), request.content()))
                            blocks.add(d.event().id());
                    }
                }
                case LIMIT -> {
                    if (!h.scope.allows(h.action(h.call(request)), request.content())) blocks.add(request.id());
                }
                case CAP -> {
                    others = h.promised(h.current());
                    others.remove(request.id());
                    var taken = new LinkedHashSet<UUID>();
                    for (var v : h.current())
                        if (v.type().equals("VERDICT")) {
                            refs.add(v.id());
                            var other = id(v.body(), "requestId");
                            if (others.contains(other)
                                    && h.byId.get(other).action().equals(request.action())) taken.add(other);
                        }
                    if (taken.size() >= h.scope.cap(request.action())) blocks.addAll(taken);
                    if (!legacy) blocks.addAll(delegated.full(others));
                }
                case FIELDS -> {
                    for (var result : path) if (finding(result, "MISSING")) blocks.add(result.id());
                }
                case TRANSFERS -> {
                    for (var gap : RequiredTransfers.missing(h, request.id())) {
                        blocks.add(gap.callEventId());
                        blocks.add(gap.sourceEventId());
                    }
                }
                case INPUT_PROOF -> {
                    for (var result : path) InputEvidence.checkRequired(h, h.call(result), refs, blocks);
                    if (executor != null) InputEvidence.checkRequired(h, executor, refs, blocks);
                }
                case RECEIPTS -> {
                    for (var other : others) {
                        var receipt = h.execution(other);
                        if (receipt == null) blocks.add(other);
                        else refs.add(receipt.id());
                    }
                }
                case CALLS -> {
                    for (var call : h.current()) {
                        if (!call.type().equals("ACCEPT")
                                || h.action(call).kind().equals("execute")) continue;
                        refs.add(call.id());
                        var ack = h.find("ACK", call.attempt());
                        var result = h.result(call.attempt());
                        if (ack != null) refs.add(ack.id());
                        if (result != null) refs.add(result.id());
                        String state = Evaluation.status(h, call, at);
                        if (!state.equals("MATCHED")
                                && !(state.equals("UNKNOWN") && Evaluation.explained(h, call, path)))
                            blocks.add(call.id());
                    }
                }
                case CONFIRM -> {
                    if ((h.scope.reconfirm().contains(request.action())
                                    || !legacy
                                            && delegated.path().stream()
                                                    .anyMatch(d -> d.scope()
                                                            .reconfirm()
                                                            .contains(request.action())))
                            && !reconfirmed()) blocks.add(request.id());
                }
                case VERIFIED -> {}
            }
            if (!blocks.isEmpty() || rule == Rule.VERIFIED) {
                match = rule;
                if (reason == null) reason = rule.code;
            }
        }
        refs.addAll(blocks);
        return new Evaluation.Decision(
                new Evaluation(value(reason), reason), checks, List.of(match.name()), skipped, refs, blocks);
    }

    static String value(String code) {
        return switch (code) {
            case "VERIFIED" -> "TRUSTED";
            case "CONFIRMATION_REQUIRED" -> "NEEDS_APPROVAL";
            case "INCOMPLETE" -> "INCOMPLETE";
            default -> "DEVIATION";
        };
    }

    private boolean finding(Stored result, String state) {
        return h.inspections.get(result.id()).findings().stream().anyMatch(f -> state.equals(f.state()));
    }

    private boolean undeclared(Stored call) {
        return call.meta().get("undeclared").asBoolean();
    }

    private boolean mismatched() {
        var body = executor.body();
        return h.run.type().equals("RECONFIRM")
                        && !request.id().equals(h.run.event().parentEventId())
                        && request.event().eventNo() <= h.run.event().eventNo()
                || !request.action().equals(h.action(executor).executes())
                || !fields(body.get("inputs").get(0).get("fields")).equals(request.content())
                || !body.get("parameters").isEmpty();
    }

    private boolean reconfirmed() {
        return h.run.type().equals("RECONFIRM")
                && num(h.run.reply(), "expiresAt") > at
                && request.id().equals(h.run.event().parentEventId())
                && request.eventHash().equals(str(h.run.meta(), "requestHash"));
    }
}
