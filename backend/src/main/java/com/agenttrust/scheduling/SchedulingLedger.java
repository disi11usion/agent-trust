package com.agenttrust.scheduling;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.gateway.ExecutionCheck;
import java.util.*;

/** Pairs committed BOOK_MEETING requests with booking rows. One instance per reconciliation pass. */
final class SchedulingLedger implements ExecutionCheck.Ledger {
    private final Map<UUID, BookingRepository.Booking> rows = new HashMap<>();

    SchedulingLedger(List<BookingRepository.Booking> bookings) {
        for (var row : bookings) rows.put(row.eventId(), row);
    }

    @Override
    public String confirm(Evidence request, Evidence result, Decision decision) {
        var row = rows.get(request.id());
        var fields = request.output();
        if (row == null
                || !row.id().toString().equals(result.output().get("bookingId"))
                || !row.decisionId().equals(decision.id())
                || !row.idempotencyKey().equals(request.requestHash())
                || row.authorizationVersion() != request.authorizationVersion()
                || !row.attendees().equals(fields.get("attendees"))
                || !row.slotStart().equals(fields.get("start"))
                || !row.slotEnd().equals(fields.get("end"))
                || !Integer.toString(row.durationMinutes()).equals(fields.get("durationMinutes"))
                || !result.output().entrySet().containsAll(fields.entrySet())) return null;
        rows.remove(request.id());
        return row.id().toString();
    }

    @Override
    public List<String> unpaired() {
        return rows.isEmpty() ? List.of() : List.of("UNPAIRED_BOOKING");
    }
}
