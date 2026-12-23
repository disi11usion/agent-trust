package com.agenttrust.scheduling;

import com.agenttrust.authorization.Grant;
import com.agenttrust.authorization.Intent;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceProfile;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.trace.TraceReport.Finding;
import com.agenttrust.trace.TraceReport.Lineage;
import java.time.Duration;
import java.time.LocalTime;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * Second example domain: look up each attendee's calendar, pick the earliest common free slot, and book it. It has
 * no money, no follow-up request and no approval step, and shares the evidence core, gateway and schema with
 * procurement.
 */
@Component
public class SchedulingDomain implements ActionDomain {
    /** Signed into every scheduling checkpoint. Never change it once tasks exist. */
    public static final String ID = "scheduling-v1";

    public static final String EXTERNAL_RULES = "scheduling-rules-3";

    @Override
    public String reviewRules(Evidence root) {
        return root != null && root.schemaVersion() == Evidence.EXTERNAL ? EXTERNAL_RULES : rulesVersion();
    }

    public static boolean validBusy(String value) {
        try {
            Slots.parse(value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static final List<String> REQUEST_FIELDS = List.of("attendees", "durationMinutes", "start", "end");

    private final EvidenceProfile profile = new EvidenceProfile(
            ID,
            Set.of(),
            Set.of(),
            this::roleAction,
            new com.agenttrust.evidence.ToolScope(
                    "LOOKUP", "calendar_freebusy", "CalendarAgent-", "attendee", "attendees", Set.of()));

    private final BookingRepository bookings;

    public SchedulingDomain(BookingRepository bookings) {
        this.bookings = bookings;
    }

    @Override
    public String rulesVersion() {
        return "scheduling-rules-2";
    }

    @Override
    public EvidenceProfile evidenceProfile() {
        return profile;
    }

    @Override
    public Intent intent(String request) {
        return MeetingIntent.parse(request).toIntent();
    }

    @Override
    public Optional<Intent> approvedIntent(String request, Evidence candidate) {
        return Optional.empty();
    }

    @Override
    public Map<String, String> authorizationScope(String request, Intent intent, Grant grant, Evidence candidate) {
        var values = grant.baseSnapshot();
        values.putAll(grant.limits());
        return values;
    }

    @Override
    public Intent recordedIntent(Evidence authorization) {
        var values = authorization.output();
        var limits = new HashMap<String, String>();
        for (var field : List.of("attendees", "durationMinutes", "windowStart", "windowEnd"))
            limits.put(field, values.get(field));
        return new Intent("BOOK_MEETING", List.of(values.get("actions").split(",")), limits);
    }

    @Override
    public Set<String> sideEffectActions() {
        return Set.of("BOOK_MEETING");
    }

    @Override
    public String roleAction(String agentId) {
        if (agentId.startsWith("CalendarAgent-")) return "LOOKUP";
        return switch (agentId) {
            case "SchedulerAgent" -> "SCHEDULE";
            case "BookingAgent" -> "BOOK_MEETING";
            default -> "";
        };
    }

    @Override
    public List<String> requestFields() {
        return REQUEST_FIELDS;
    }

    @Override
    public void checkEvidence(
            EvidenceGraph graph, Evidence authorization, List<String> missing, List<Finding> findings) {
        SchedulingEvidence.check(graph, authorization, missing, findings);
    }

    @Override
    public List<Lineage> lineage(EvidenceGraph graph, Evidence authorization, Evidence request) {
        return SchedulingLineage.recover(graph, authorization);
    }

    @Override
    public List<Finding> checkRequest(Evidence request, Map<String, String> scope) {
        var findings = new ArrayList<Finding>();
        var fields = request.output();
        for (var field : List.of("attendees", "durationMinutes")) {
            if (!scope.get(field).equals(fields.get(field)))
                findings.add(new Finding("MISMATCH_" + field, request.id(), scope.get(field), fields.get(field)));
        }
        Slots.Range slot;
        try {
            slot = Slots.slot(fields);
        } catch (IllegalArgumentException invalid) {
            findings.add(
                    new Finding("INVALID_SLOT", request.id(), "HH:mm", fields.get("start") + "-" + fields.get("end")));
            return findings;
        }
        var start = slot.start();
        var end = slot.end();
        if (start.isBefore(LocalTime.parse(scope.get("windowStart")))
                || end.isAfter(LocalTime.parse(scope.get("windowEnd")))
                || !start.isBefore(end)) {
            findings.add(new Finding(
                    "OUTSIDE_WINDOW",
                    request.id(),
                    scope.get("windowStart") + "-" + scope.get("windowEnd"),
                    start + "-" + end));
        } else if (Duration.between(start, end).toMinutes() != Long.parseLong(scope.get("durationMinutes"))) {
            findings.add(new Finding("DURATION", request.id(), scope.get("durationMinutes"), start + "-" + end));
        }
        return findings;
    }

    @Override
    public Optional<String> approvalReason(Map<String, String> scope, Evidence request) {
        return Optional.empty();
    }

    @Override
    public ExecutionCheck.Ledger ledger(UUID taskId) {
        return new SchedulingLedger(bookings.bookings(taskId));
    }
}
