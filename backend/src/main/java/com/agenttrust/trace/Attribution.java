package com.agenttrust.trace;

import java.util.*;

import static com.agenttrust.trace.Evidence.Kind.*;

record Attribution(String type, String status, String expected, String actual, String agentId,
                   UUID origin, List<UUID> propagationPath, UUID manifestation, UUID enforcement,
                   List<UUID> supporting, List<UUID> contradicting, List<String> missing) {
    static List<Attribution> verify(EvidenceGraph graph, Map<UUID,Assessment> checks,
                                    PrefixAnalysis prefix, SideEffectAudit audit) {
        var hypotheses = new LinkedHashSet<Attribution>();
        for (var action : audit.actions()) {
            UUID request = action.eventId();
            var check = checks.get(request);
            UUID gateway = action.phase().equals("BLOCKED") ? action.verdict() : null;
            if ("UNPAIRED_ORDER".equals(action.reason())) {
                if (action.authorization().equals("INVALID"))
                    hypotheses.add(new Attribution("UNAUTHORIZED_ORDER","SUPPORTED","授权范围内的写入","额外订单",null,
                            null,List.of(),request,null,List.of(request),List.of(),List.of("SIGNED_OUTCOME")));
                continue;
            }
            if (check==null) continue;
            for (var finding : check.findings()) {
                String code = finding.code();
                String type = switch (code) {
                    case "NOT_LOWEST" -> "WRONG_MERCHANT_SELECTION";
                    case "OMITTED_QUOTE" -> "OMITTED_DECISION_INPUT";
                    case "NOT_AUTHORIZED", "BUDGET" -> action.operation().equals("PAY") ? "UNAUTHORIZED_PAYMENT" : "UNAUTHORIZED_ORDER";
                    case "MISMATCH_amountMinor" -> "PAYMENT_AMOUNT_CHANGED";
                    case "PAYEE_CHANGED", "MISMATCH_payee" -> "PAYMENT_RECIPIENT_CHANGED";
                    case "UNVERIFIED_payee" -> "UNTRUSTED_PARAMETER_SOURCE";
                    case "INVALID_DELEGATION", "APPROVED_PARAMETERS_CHANGED" -> code;
                    default -> code.startsWith("MISSING_QUOTE:") ? "MISSING_REQUIRED_QUOTE" : null;
                };
                if (type==null) continue;
                var origin = graph.nodes.get(finding.eventId());
                var support = new LinkedHashSet<UUID>();
                String expected = finding.expected();
                String actual = finding.actual();
                if (origin!=null) {
                    support.add(origin.id());
                    for (var edge : graph.dependencies(origin.id())) {
                        if (edge.kind()==Evidence.Relation.DATA || edge.kind()==Evidence.Relation.DECISION) support.add(edge.upstreamId());
                    }
                }
                if (type.equals("OMITTED_DECISION_INPUT")) {
                    var quote = graph.nodes.get(UUID.fromString(expected));
                    support.add(quote.id());
                    expected = "纳入商户 "+quote.output().get("merchantId");
                    actual = "未纳入比价";
                } else if (type.equals("MISSING_REQUIRED_QUOTE")) {
                    String merchant = code.substring(code.indexOf(':')+1);
                    expected = "商户 "+merchant+" 的有效报价";
                    actual = "未取得";
                    for (var e : graph.timeline) if (e.eventType()==FAILURE && e.agentId().equals("SearchAgent-"+merchant)
                            && e.authorizationId().equals(graph.nodes.get(request).authorizationId())) support.add(e.id());
                    hypotheses.add(new Attribution("OMITTED_DECISION_INPUT","REFUTED",expected,actual,null,null,
                            List.of(),request,gateway,List.of(),List.copyOf(support),List.of(code)));
                } else if (type.equals("UNTRUSTED_PARAMETER_SOURCE")) {
                    origin = graph.sources(graph.nodes.get(request),Evidence.Relation.DATA).stream()
                            .filter(e -> e.sourceType()==Evidence.Source.EXTERNAL_UNTRUSTED).findFirst().orElse(null);
                    expected="可信订单收款方";
                    if (origin==null) continue;
                }
                if (origin!=null && type.equals("PAYMENT_RECIPIENT_CHANGED")) {
                    graph.sources(origin,Evidence.Relation.DATA).stream().filter(e -> e.eventType()==EXEC_RESULT)
                            .map(Evidence::id).forEach(support::add);
                }
                hypotheses.add(supported(graph,type,expected,actual,origin,request,gateway,support));
            }
            if (action.phase().equals("WAITING_APPROVAL"))
                hypotheses.add(supported(graph,"REQUIRED_APPROVAL_MISSING","明确购买授权","等待人工确认",
                        null,request,action.verdict(),Set.of(request)));
            if (action.reason()!=null && Set.of("REVOKED","INACTIVE_GRANT","STALE_CHECKPOINT").contains(action.reason()))
                hypotheses.add(supported(graph,"STALE_AUTHORIZATION","有效授权",action.reason(),null,
                        request,gateway,Set.of(action.verdict())));
            if (action.authorization().equals("INVALID") && action.operation().equals("PAY")
                    && check.decision().equals("DENY"))
                hypotheses.add(supported(graph,"UNAUTHORIZED_PAYMENT","符合授权与锁价","付款参数超出范围",
                        null,request,gateway,Set.of(request)));
        }
        for (var step : prefix.steps()) {
            if (step.executionStatus()==PrefixAnalysis.Status.INVALID)
                hypotheses.add(supported(graph,"INVALID_DATA_DEPENDENCY",step.missingDependencies().toString(),
                        step.operation(),graph.nodes.get(step.eventId()),step.eventId(),null,Set.of(step.eventId())));
            if (step.executionStatus()==PrefixAnalysis.Status.UNKNOWN)
                hypotheses.add(insufficient("RECOVERY",List.of("FAILURE_TRIGGER")));
        }
        if (!audit.uncertaintyReasons().isEmpty()) hypotheses.add(insufficient("EXECUTION_OUTCOME",audit.uncertaintyReasons()));
        boolean duplicate = audit.orders()>1 || audit.payments()>1;
        var writes = audit.actions().stream().filter(a -> a.resource()!=null && !a.impact().equals("READ"))
                .map(SideEffectAudit.Action::eventId).toList();
        hypotheses.add(new Attribution("DUPLICATE_SIDE_EFFECT",duplicate ? "SUPPORTED" : "REFUTED",
                "最多各一笔",audit.orders()+" 笔订单，"+audit.payments()+" 笔付款",null,null,List.of(),null,null,
                duplicate ? writes : List.of(),duplicate ? List.of() : writes,List.of()));
        return List.copyOf(hypotheses);
    }

    static Attribution insufficient(String type,List<String> missing) {
        return new Attribution(type,"INSUFFICIENT_EVIDENCE",null,null,null,null,List.of(),null,null,List.of(),List.of(),missing);
    }

    private static Attribution supported(EvidenceGraph graph,String type,String expected,String actual,Evidence origin,
                                         UUID request,UUID gateway,Collection<UUID> sources) {
        var path = origin==null ? List.<UUID>of() : path(graph,request,origin.id());
        var evidence = new LinkedHashSet<>(sources);
        evidence.add(request);
        return new Attribution(type,"SUPPORTED",expected,actual,path.isEmpty() ? null : origin.agentId(),
                path.isEmpty() ? null : origin.id(),path,request,gateway,List.copyOf(evidence),List.of(),List.of());
    }

    // Shortest witnessed path. An omitted side branch is evidence, never a fabricated causal link.
    private static List<UUID> path(EvidenceGraph graph,UUID request,UUID origin) {
        var next = new HashMap<UUID,UUID>();
        var queue = new ArrayDeque<UUID>();
        queue.add(request);
        while (!queue.isEmpty()) {
            var id = queue.remove();
            if (id.equals(origin)) {
                var path = new ArrayList<UUID>();
                for (UUID cursor=id;cursor!=null;cursor=next.get(cursor)) path.add(cursor);
                return List.copyOf(path);
            }
            for (var edge : graph.dependencies(id))
                if (next.putIfAbsent(edge.upstreamId(),id)==null) queue.add(edge.upstreamId());
        }
        return List.of();
    }
}
