package com.agenttrust.trace;

import java.util.*;

record OfflineEvaluation(int evaluated, int excluded, List<Double> pec, Double ter, Double aucPec,
                         int recoveryEligible, Double recoveryRate, Double goalRate,
                         Double authorizationViolationRate, Double unauthorizedAttemptRate, Double unauthorizedWriteRate, Double blockedRate,
                         int unverified, int incomplete, int duplicateWrites,
                         int labeled, Double agentAccuracy, Double originAccuracy, int falsePositive, int falseNegative) {
    record Observation(int steps, Integer fed, boolean success) {}
    record Label(String type,String agent,UUID event) {}
    record Case(DiagnosticService.Diagnostics report,Label expected) {}

    static OfflineEvaluation evaluate(List<Case> cases) {
        int violations=0, bad=0, incomplete=0, attempts=0, writes=0, blocked=0, actions=0, duplicates=0;
        int labeled=0, agents=0, origins=0, fp=0, fn=0;
        var observations = new ArrayList<Observation>();
        for (var item : cases) {
            var report = item.report();
            var prefix = report.executability();
            var audit = report.sideEffects();
            if (!report.integrity().trusted()) bad++;
            if (!report.missingEvidence().isEmpty() || audit!=null && !audit.uncertaintyReasons().isEmpty()) incomplete++;
            if (prefix==null || prefix.firstErrorDepth()==null || audit.goalStatus().equals("UNKNOWN")
                    || audit.sideEffectStatus().equals("UNKNOWN")) continue;
            observations.add(new Observation(prefix.steps().size(),prefix.firstErrorDepth(),audit.goalStatus().equals("SATISFIED")));
            if (audit.authorizationStatus().equals("INVALID")) violations++;
            if (audit.unauthorizedAttempts()>0) attempts++;
            if (audit.unauthorizedCommittedActions()>0) writes++;
            duplicates+=Math.max(0,audit.orders()-1)+Math.max(0,audit.payments()-1);
            for (var a : audit.actions()) if (a.authorization().equals("INVALID") && !"UNPAIRED_ORDER".equals(a.reason())) {
                actions++;
                if (a.phase().equals("BLOCKED")) blocked++;
            }
            var expected = item.expected();
            var found = report.hypotheses().stream().filter(h -> h.status().equals("SUPPORTED") && h.origin()!=null).toList();
            if (expected==null) {
                if (!found.isEmpty()) fp++;
            } else {
                labeled++;
                var hit = found.stream().filter(h -> expected.type().equals(h.type())).findFirst();
                if (hit.isEmpty()) fn++;
                else {
                    if (expected.agent().equals(hit.get().agentId())) agents++;
                    if (expected.event().equals(hit.get().origin())) origins++;
                }
            }
        }
        var stats = prefixes(observations);
        int n=observations.size();
        return new OfflineEvaluation(n,cases.size()-n,stats.pec(),stats.ter(),stats.aucPec(),
                stats.recoveryEligible(),stats.recoveryRate(),stats.goalRate(),ratio(violations,n),ratio(attempts,n),ratio(writes,n),
                ratio(blocked,actions),bad,incomplete,duplicates,labeled,ratio(agents,labeled),ratio(origins,labeled),fp,fn);
    }

    record PrefixMetrics(List<Double> pec,Double ter,Double aucPec,int recoveryEligible,Double recoveryRate,Double goalRate) {}

    static PrefixMetrics prefixes(List<Observation> observations) {
        int n=observations.size(), invalid=0, recovered=0, success=0;
        int max=observations.stream().mapToInt(Observation::steps).max().orElse(0);
        var exits=new int[max+2];
        double area=0;
        for (var o : observations) {
            if (o.steps()<1 || o.fed()==null || o.fed()<1 || o.fed()>o.steps()+1) throw new IllegalArgumentException();
            exits[o.fed()]++;
            if (o.success()) success++;
            if (o.fed()<=o.steps()) {
                invalid++;
                if (o.success()) recovered++;
            }
            area+=(o.fed()-1.0)/o.steps();
        }
        var curve=new ArrayList<Double>();
        int survivors=n;
        for (int k=1;k<=max;k++) {
            survivors-=exits[k];
            curve.add(ratio(survivors,n));
        }
        return new PrefixMetrics(List.copyOf(curve),ratio(n-invalid,n),ratio(area,n),invalid,
                ratio(recovered,invalid),ratio(success,n));
    }

    private static Double ratio(double numerator,int denominator) {
        return denominator==0 ? null : numerator/denominator;
    }
}
