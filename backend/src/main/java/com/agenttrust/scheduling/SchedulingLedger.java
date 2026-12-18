package com.agenttrust.scheduling;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.trace.TraceReport.Finding;
import java.util.*;

/** Pairs committed BOOK_MEETING requests with booking rows. One instance per reconciliation pass. */
final class SchedulingLedger implements ExecutionCheck.Ledger {
    private final Map<UUID, BookingRepository.Booking> rows = new HashMap<>();

    SchedulingLedger(List<BookingRepository.Booking> bookings) {
        for (var row : bookings) rows.put(row.eventId(), row);
    }

    @Override
    public String confirm(Evidence request, Evidence result, Decision decision, List<Finding> findings) {
        var row = rows.get(request.id());
        var fields = request.output();
        if (row == null) return null;
        Slots.Range expected;
        try {
            expected = Slots.slot(fields);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (!row.slotStart().equals(expected.start()) || !row.slotEnd().equals(expected.end())) {
            ExecutionCheck.matches(
                    request,
                    result,
                    Map.of(
                            "start",
                            row.slotStart().toString(),
                            "end",
                            row.slotEnd().toString()),
                    findings);
            return null;
        }
        if (!row.id().toString().equals(result.output().get("bookingId"))
                || !row.decisionId().equals(decision.id())
                || !row.idempotencyKey().equals(request.requestHash())
                || row.authorizationVersion() != request.authorizationVersion()
                || !ExecutionCheck.matches(
                        request,
                        result,
                        Map.of(
                                "attendees",
                                row.attendees(),
                                "durationMinutes",
                                Integer.toString(row.durationMinutes())),
                        findings)
                || !result.output().entrySet().containsAll(fields.entrySet())) return null;
        rows.remove(request.id());
        return row.id().toString();
    }

    @Override
    public List<String> unpaired() {
        return rows.isEmpty() ? List.of() : List.of("UNPAIRED_BOOKING");
    }
}
