package com.agenttrust.scheduling;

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
            String slotStart,
            String slotEnd,
            int durationMinutes,
            String idempotencyKey) {}

    public UUID book(
            UUID task, UUID event, int version, UUID decision, Map<String, String> fields, String requestHash) {
        return jdbc.sql("""
                INSERT INTO meeting_bookings(task_id,event_id,authorization_version,decision_id,attendees,
                                             slot_start,slot_end,duration_minutes,idempotency_key)
                VALUES (:task,:event,:version,:decision,:attendees,CAST(:start AS time),CAST(:end AS time),
                        :minutes,:key) RETURNING id
                """)
                .param("task", task)
                .param("event", event)
                .param("version", version)
                .param("decision", decision)
                .param("attendees", fields.get("attendees"))
                .param("start", fields.get("start"))
                .param("end", fields.get("end"))
                .param("minutes", Integer.parseInt(fields.get("durationMinutes")))
                .param("key", requestHash)
                .query(UUID.class)
                .single();
    }

    public List<Booking> bookings(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,decision_id,authorization_version,attendees,to_char(slot_start,'HH24:MI') AS slot_start,
                       to_char(slot_end,'HH24:MI') AS slot_end,duration_minutes,idempotency_key
                FROM meeting_bookings WHERE task_id=:task
                """).param("task", task).query(Booking.class).list();
    }
}
