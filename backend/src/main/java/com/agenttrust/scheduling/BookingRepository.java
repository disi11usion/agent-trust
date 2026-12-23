package com.agenttrust.scheduling;

import java.time.LocalTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The scheduling side-effect ledger: one simulated calendar booking per task. */
@Repository
public class BookingRepository {
    private final JdbcClient jdbc;

    public BookingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Booking(
            UUID id,
            UUID eventId,
            UUID decisionId,
            int authorizationVersion,
            String attendees,
            LocalTime slotStart,
            LocalTime slotEnd,
            int durationMinutes,
            String idempotencyKey) {}

    public List<Booking> bookings(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,decision_id,authorization_version,attendees,slot_start,
                       slot_end,duration_minutes,idempotency_key
                FROM meeting_bookings WHERE task_id=:task
                """).param("task", task).query(Booking.class).list();
    }
}
