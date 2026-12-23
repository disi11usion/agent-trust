package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation;
import static com.agenttrust.evidence.Evidence.Source.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.trace.TraceReport;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SchedulingIntegrityIntegrationTest extends SchedulingTestSupport {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "BRANCH",
                "OTHER_DECISION",
                "CALENDAR_SOURCE",
                "TOOL",
                "ATTENDEE",
                "LOOKUPS",
                "BOOKING",
                "EXTRA",
                "DUPLICATE",
                "SOURCE_ID"
            })
    void signedSubstitutionIsLocated(String fault) {
        var task = service.submit(user, TWO).task();
        var confirmed = workflow.confirm(task.id(), user, 1, SchedulingDomain.ID);
        var w = confirmed.writer();
        var auth = confirmed.authorization();
        var returns = new ArrayList<Evidence>();
        Evidence first = null;
        Evidence bad = null;
        var people = switch (fault) {
            case "EXTRA" -> List.of("ann", "bob", "cai");
            case "DUPLICATE" -> List.of("ann", "bob", "ann");
            default -> List.of("ann", "bob");
        };
        for (String person : people) {
            boolean initial = first == null;
            var call = w.accept(
                    "CalendarAgent-" + person,
                    "LOOKUP",
                    auth,
                    Map.of(
                            "attendee", initial && fault.equals("ATTENDEE") ? "bob" : person,
                            "tool", initial && fault.equals("TOOL") ? "other" : "calendar_freebusy"));
            if (initial && Set.of("ATTENDEE", "TOOL").contains(fault)) bad = call;
            var ingest = w.step(INGEST, call, Map.of("attendee", person, "busy", ""), TRUSTED_TOOL);
            var answer = w.step(
                    RETURN,
                    ingest,
                    ingest.output(),
                    DERIVED,
                    new Ref(Relation.DATA, !initial && fault.equals("CALENDAR_SOURCE") ? first : ingest));
            if (!initial && fault.equals("CALENDAR_SOURCE")) bad = answer;
            if (initial) first = ingest;
            returns.add(answer);
        }
        var ids = String.join(",", returns.stream().map(e -> e.id().toString()).toList());
        var scheduler = w.accept(
                "SchedulerAgent",
                "SCHEDULE",
                auth,
                Map.of("lookupIds", fault.equals("LOOKUPS") ? ids + "," + ids : ids));
        if (fault.equals("LOOKUPS")) bad = scheduler;
        var values = Map.of("start", "09:00", "end", "09:30", "attendees", "ann,bob", "durationMinutes", "30");
        var decision = w.step(
                DECISION,
                scheduler,
                values,
                AGENT_GENERATED,
                returns.stream().map(e -> new Ref(Relation.DECISION, e)).toArray(Ref[]::new));
        Evidence source = decision;
        if (fault.equals("BRANCH")) {
            var alternative = w.accept("SchedulerAgent", "SCHEDULE", auth, Map.of("lookupIds", ids));
            source = w.step(
                    INGEST,
                    alternative,
                    Map.of("start", "14:00", "end", "14:30", "attendees", "ann,bob", "durationMinutes", "30"),
                    TRUSTED_TOOL);
        }
        if (fault.equals("OTHER_DECISION")) {
            var alternative = w.accept("SchedulerAgent", "SCHEDULE", auth, Map.of("lookupIds", ids));
            source = w.step(
                    DECISION,
                    alternative,
                    values,
                    AGENT_GENERATED,
                    returns.stream().map(e -> new Ref(Relation.DECISION, e)).toArray(Ref[]::new));
        }
        var scheduled = w.step(RETURN, decision, source.output(), DERIVED, new Ref(Relation.DATA, source));
        if (source != decision) bad = scheduled;
        var args = new HashMap<>(scheduled.output());
        args.put(
                "sourceId",
                (fault.equals("SOURCE_ID") ? decision : scheduled).id().toString());
        if (fault.equals("BOOKING")) args.put("durationMinutes", "60");
        var booking = w.accept("BookingAgent", "BOOK_MEETING", scheduled, args);
        if (Set.of("SOURCE_ID", "BOOKING").contains(fault)) bad = booking;
        var request = w.step(EXEC_REQ, booking, scheduled.output(), AGENT_GENERATED, new Ref(Relation.DATA, scheduled));
        var outcome = gateway.enter(task, request.id(), "STANDARD");
        var review = traces.review(request.id(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(review.report().businessCompleteness()).isFalse();
        if (bad != null) assertThat(outcome.assessment().firstDeviation()).isEqualTo(bad.id());
        assertThat(bookings.bookings(task.id())).isEmpty();
    }

    @Test
    void signedDoubleAcceptanceBreaksStructureOnly() {
        var task = service.submit(user, TWO).task();
        var confirmed = workflow.confirm(task.id(), user, 1, SchedulingDomain.ID);
        var w = confirmed.writer();
        var call = w.accept(
                "CalendarAgent-ann",
                "LOOKUP",
                confirmed.authorization(),
                Map.of("attendee", "ann", "tool", "calendar_freebusy"));
        var all = evidence.events(task.id(), Long.MAX_VALUE);
        // Bypass the new unique-attempt guard only to construct a signed, malformed legacy graph.
        var resumed = new com.agenttrust.evidence.EvidenceRecorder(
                evidence,
                org.mockito.Mockito.mock(com.agenttrust.evidence.CallJournal.class),
                keys,
                domain.evidenceProfile(),
                task.id(),
                all);
        var duplicate = resumed.step(ACCEPT, all.get(all.size() - 2), call.input(), Map.of(), TRUSTED_PLATFORM);
        var failed = resumed.step(FAILURE, duplicate, Map.of("error", "TIMEOUT"), TRUSTED_PLATFORM);
        var report = traces.review(failed.id(), user).report();
        assertThat(report.integrity().signatureValid()).isTrue();
        assertThat(report.integrity().hashDagValid()).isTrue();
        assertThat(report.integrity().structuralIntegrity()).isFalse();
        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.INVALID);
    }
}
