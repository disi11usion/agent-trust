package com.agenttrust.scheduling;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Executor;
import java.util.*;

/** A booking is written inline and finishes the task; there is no follow-up request. */
final class SchedulingExecutor implements Executor {
    private final BookingRepository bookings;

    SchedulingExecutor(BookingRepository bookings) {
        this.bookings = bookings;
    }

    @Override
    public Stage stage(String action) {
        if (!"BOOK_MEETING".equals(action)) throw new IllegalArgumentException("Not a scheduling side effect");
        return Stage.INLINE;
    }

    @Override
    public String resourceField(String action) {
        return "bookingId";
    }

    @Override
    public Map<String, String> commit(Evidence request, String requestHash, UUID decisionId) {
        var id = bookings.book(
                request.taskId(),
                request.id(),
                request.authorizationVersion(),
                decisionId,
                request.output(),
                requestHash);
        var values = new HashMap<>(request.output());
        values.put("bookingId", id.toString());
        return values;
    }
}
