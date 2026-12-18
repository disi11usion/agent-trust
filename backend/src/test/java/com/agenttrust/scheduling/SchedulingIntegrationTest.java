package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation;
import static com.agenttrust.evidence.Evidence.Source.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceReport;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The second domain runs through the same schema, recorder, verifier, reconstruction and gateway. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class SchedulingIntegrationTest {
    private static final String TWO = "为ann,bob预约一个30分钟会议";
    private static final String THREE = "为ann,bob,cai预约一个30分钟会议";
    private final String user = UUID.randomUUID().toString();

    @Autowired
    SchedulingService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    TaskRepository tasks;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    BookingRepository bookings;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    CriticalGateway gateway;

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

    private com.agenttrust.gateway.CriticalGateway.Outcome run(String text, SchedulingService.Scenario inputs) {
        var proposal = service.submit(user, text);
        assertThat(proposal.task().domainId()).isEqualTo(SchedulingDomain.ID);
        assertThat(proposal.actions()).containsExactly("LOOKUP", "SCHEDULE", "BOOK_MEETING");
        return service.confirm(proposal.task().id(), user, 1, inputs);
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

    @Autowired
    com.agenttrust.evidence.PlatformKeys keys;

    @Autowired
    SchedulingDomain domain;

    @ParameterizedTest
    @ValueSource(strings = {"deviation", "rules", "result", "row", "hash", "resource"})
    void aBrokenExecutionLinkCannotConfirmBooking(String mode) {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        var statement = switch (mode) {
            case "deviation" -> "UPDATE policy_decisions SET first_deviation_event_id=event_id WHERE task_id=:task";
            case "rules" -> "UPDATE policy_decisions SET rule_results='[{}]' WHERE task_id=:task";
            case "row" -> "DELETE FROM meeting_bookings WHERE task_id=:task";
            case "hash" -> "UPDATE meeting_bookings SET idempotency_key=repeat('0',64) WHERE task_id=:task";
            case "resource" -> "UPDATE meeting_bookings SET id=gen_random_uuid() WHERE task_id=:task";
            default ->
                "UPDATE execution_events SET signature='broken' WHERE task_id=:task AND event_type='EXEC_RESULT'";
        };
        assertThat(jdbc.sql(statement).param("task", outcome.taskId()).update()).isOne();
        var review = traces.review(outcome.eventId(), user);
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(review.execution().resource()).isNull();
        assertThat(review.execution().gaps()).isNotEmpty();
    }

    @Test
    void booksEarliestCommonSlotThroughTheSharedGateway() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(outcome.paymentRequestId()).isNull();
        assertThat(tasks.owned(outcome.taskId(), user).status()).isEqualTo(TaskStatus.COMPLETED);

        var review = traces.review(outcome.eventId(), user);
        var report = review.report();
        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(report.current().output()).containsEntry("start", "11:00").containsEntry("end", "11:30");
        assertThat(review.requestPreview())
                .containsEntry("attendees", "ann,bob")
                .containsEntry("upstreamDecision", "ALLOW");
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        assertThat(review.execution().resource()).isEqualTo(outcome.receipt());
        assertThat(review.recordedDecisionStatus()).isEqualTo("VERIFIED");
        assertThat(report.parameterPaths().get("start")).hasSizeGreaterThanOrEqualTo(4);
        assertThat(bookings.bookings(outcome.taskId())).hasSize(1);
    }

    @Test
    void omittedAttendeeIsAFindingEvenThoughEverySignatureIsValid() {
        var outcome = run(THREE, SchedulingService.Scenario.OMIT_LAST_ATTENDEE);
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.DENY);
        var report = traces.review(outcome.eventId(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.missingEvidence()).contains("DECISION_INPUT:cai");
        assertThat(report.anomalies())
                .extracting(TraceReport.Finding::code)
                .contains("OMITTED_ATTENDEE", "SLOT_CONFLICT");
        assertThat(bookings.bookings(outcome.taskId())).isEmpty();
        assertThat(tasks.owned(outcome.taskId(), user).status()).isEqualTo(TaskStatus.DENIED);
    }

    @Test
    void laterSlotIsDeniedAsNotEarliest() {
        var outcome = run(TWO, SchedulingService.Scenario.LATE_SLOT);
        assertThat(outcome.assessment().reasonCode()).isEqualTo("NOT_EARLIEST");
        assertThat(bookings.bookings(outcome.taskId())).isEmpty();
    }

    @Test
    void tracesBothBusyListsAndDuration() {
        var report = traces.review(run(TWO, SchedulingService.Scenario.STANDARD).eventId(), user)
                .report();
        var path = report.parameterPaths().get("start");
        var events = report.executionTimeline().stream()
                .filter(e -> path.contains(e.id()))
                .toList();
        assertThat(events.stream().filter(e -> e.eventType() != AUTHORIZE).map(Evidence::eventType))
                .containsExactly(INGEST, RETURN, INGEST, RETURN, DECISION, RETURN, EXEC_REQ);
        for (var hop : report.parameterLineage()) {
            var e = events.stream()
                    .filter(v -> v.id().equals(hop.eventId()))
                    .findFirst()
                    .orElseThrow();
            if (hop.field().equals("busy")) {
                assertThat(hop.sources())
                        .containsExactly(new TraceReport.Origin(
                                e.parentEventId(), "busy", e.output().get("busy"), TRUSTED_TOOL));
            }
            if (e.eventType() == DECISION && hop.field().equals("start"))
                assertThat(hop.sources().stream()
                                .filter(o -> o.field().equals("busy"))
                                .map(TraceReport.Origin::eventId))
                        .containsExactlyInAnyOrderElementsOf(events.stream()
                                .filter(v -> v.action().equals("LOOKUP") && v.eventType() == RETURN)
                                .map(Evidence::id)
                                .toList());
            if (e.eventType() == DECISION && hop.field().equals("end"))
                assertThat(hop.sources())
                        .extracting(TraceReport.Origin::field)
                        .containsExactly("start", "durationMinutes");
        }
        for (String name : List.of("end", "attendees", "durationMinutes"))
            assertThat(report.parameterPaths().get(name))
                    .contains(report.authorization().id());
        assertThat(report.parameterPaths().get("end")).containsAll(path);
        var chosen = events.stream()
                .filter(e -> e.eventType() == DECISION)
                .findFirst()
                .orElseThrow();
        var scheduled = events.stream()
                .filter(e -> e.eventType() == RETURN && e.action().equals("SCHEDULE"))
                .findFirst()
                .orElseThrow();
        for (String field : SchedulingDomain.REQUEST_FIELDS) {
            assertThat(report.parameterLineage())
                    .anyMatch(h -> h.eventId().equals(report.currentEventId())
                            && h.field().equals(field)
                            && h.sources()
                                    .equals(List.of(new TraceReport.Origin(
                                            scheduled.id(),
                                            field,
                                            scheduled.output().get(field),
                                            DERIVED))));
            assertThat(report.parameterLineage())
                    .anyMatch(h -> h.eventId().equals(scheduled.id())
                            && h.field().equals(field)
                            && h.sources()
                                    .equals(List.of(new TraceReport.Origin(
                                            chosen.id(), field, chosen.output().get(field), AGENT_GENERATED))));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 1000000, 60000000})
    void shiftedBookingIsNotCommitted(int micros) {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        // Model an existing nonconforming V5 row. DDL rolls back with this test.
        jdbc.sql("ALTER TABLE meeting_bookings DROP CONSTRAINT IF EXISTS booking_minute_precision")
                .update();
        assertThat(jdbc.sql("""
            UPDATE meeting_bookings SET slot_start=slot_start+:n * interval '1 microsecond',
            slot_end=slot_end+:n * interval '1 microsecond' WHERE task_id=:task
            """)
                        .param("n", micros)
                        .param("task", outcome.taskId())
                        .update())
                .isOne();
        var review = traces.review(outcome.eventId(), user);
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.recordedDecisionStatus()).isEqualTo("VERIFIED");
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(review.execution().resource()).isNull();
        assertThat(review.execution().gaps()).contains("UNPAIRED_BOOKING");
        assertThat(review.execution()).extracting("findings").asString().contains("LEDGER_MISMATCH", "11:00", "start");
    }

    @Test
    void databaseRejectsNewFractionalBookings() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        assertThatThrownBy(() -> jdbc.sql("""
            UPDATE meeting_bookings SET slot_start=slot_start+interval '0.1 second',
            slot_end=slot_end+interval '0.1 second' WHERE task_id=:task
            """).param("task", outcome.taskId()).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void foreignOrderCannotHideBehindVerifiedBooking() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        jdbc.sql("""
            INSERT INTO orders(task_id,event_id,authorization_version,product_id,merchant_id,amount_minor,currency,quantity)
            VALUES(:task,:event,1,'KB-1','A',100,'CNY',1)
            """)
                .param("task", outcome.taskId())
                .param("event", outcome.eventId())
                .update();
        var check = traces.review(outcome.eventId(), user).execution();
        assertThat(check.status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(check.gaps()).contains("UNPAIRED_ORDER");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "09:00-10:00,",
                ",",
                ",09:00-10:00",
                "09:00-10:00-",
                "09:00-10:00,,11:00-12:00",
                "25:00-26:00",
                "10:00-09:00",
                "09:00:00-10:00"
            })
    void strictBusyLists(String value) {
        assertThatThrownBy(() -> Slots.parse(value)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NO_COMMON_SLOT", "INVALID_TOOL_RESULT", "EMPTY", "MALFORMED", "TOOL_EXCEPTION", "TIMEOUT"})
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void signedFailureSurvivesCommit(String mode) {
        var task = service.submit(user, TWO).task();
        var outcome = service.confirm(task.id(), user, 1, SchedulingService.Scenario.STANDARD, q -> {
            if (q.attendee().equals("ann")) return new SchedulingAgents.Availability(q, "");
            return switch (mode) {
                case "NO_COMMON_SLOT" -> new SchedulingAgents.Availability(q, "09:00-18:00");
                case "TOOL_EXCEPTION" -> throw new IllegalStateException("private");
                case "TIMEOUT" -> {
                    java.util.concurrent.locks.LockSupport.parkNanos(4_000_000_000L);
                    yield null;
                }
                case "EMPTY" -> null;
                case "MALFORMED" -> new SchedulingAgents.Availability(q, "09:00-10:00,");
                default -> new SchedulingAgents.Availability(new SchedulingAgents.Lookup("cai"), "");
            };
        });
        assertThat(tasks.owned(task.id(), user).status()).isEqualTo(TaskStatus.FAILED);
        var review = traces.review(outcome.eventId(), user);
        var report = review.report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.current().eventType()).isEqualTo(FAILURE);
        assertThat(report.current().output())
                .containsEntry("error", Set.of("EMPTY", "MALFORMED").contains(mode) ? "INVALID_TOOL_RESULT" : mode);
        if (mode.equals("INVALID_TOOL_RESULT")) {
            assertThat(report.current().output())
                    .containsEntry("expected", "bob")
                    .containsEntry("actual", "cai");
        }
        assertThat(review.historicalAssessment()).isNull();
        assertThat(review.recordedDecision()).isNull();
        assertThat(review.requestPreview()).isNull();
        assertThat(review.execution().status().name()).isEqualTo("NOT_REQUESTED");
        var events = traces.history(task.id(), user).events();
        assertThat(events).noneMatch(e -> Set.of(EXEC_REQ, VERDICT, EXEC_RESULT).contains(e.eventType()));
        assertThat(bookings.bookings(task.id())).isEmpty();
        if (mode.equals("NO_COMMON_SLOT")) {
            assertThat(report.current().agentId()).isEqualTo("SchedulerAgent");
            assertThat(events.stream()
                            .filter(e -> e.eventType() == INGEST
                                    && report.causalNodes().contains(e.id())))
                    .hasSize(2);
        }
        assertThatThrownBy(() -> traces.review(outcome.eventId(), "other")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void domainIdIsBoundIntoEverySignature() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        var events = evidence.events(outcome.taskId(), Long.MAX_VALUE);
        var graph = new EvidenceGraph(
                outcome.taskId(), outcome.eventId(), events, evidence.edges(outcome.taskId(), Long.MAX_VALUE));
        assertThat(verifier.verify(graph, SchedulingDomain.ID).trusted()).isTrue();
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isFalse();
        // Relabelling the task cannot move its evidence under another domain's rules.
        assertThatThrownBy(() -> jdbc.sql("UPDATE tasks SET domain_id='procurement-v1' WHERE id=:task")
                        .param("task", outcome.taskId())
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void schedulingGrantCannotCarryProcurementActions() {
        var task = service.submit(user, TWO).task();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO authorizations(task_id,user_id,domain_id,version,intent_version,allowed_actions,
                                                   limits,expires_at)
                        SELECT task_id,:user,domain_id,1,1,ARRAY['LOOKUP','PAY'],limits,now()+interval '1 hour'
                        FROM user_intents WHERE task_id=:task
                        """)
                        .param("task", task.id())
                        .param("user", user)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unsupportedTextAndWrongDomainAreRejected() {
        assertThatThrownBy(() -> service.submit(user, "为ann预约一个30分钟会议")).isInstanceOf(ResponseStatusException.class);
        var procurement = workflow.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算500元", ProcurementDomain.ID);
        assertThatThrownBy(() -> service.confirm(procurement.task().id(), user, 1, SchedulingService.Scenario.STANDARD))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(tasks.owned(procurement.task().id(), user).status()).isEqualTo(TaskStatus.PENDING_CONFIRMATION);
    }
}
