-- Enforce minute precision on writes without rewriting or hiding existing invalid rows.
ALTER TABLE meeting_bookings ADD CONSTRAINT booking_minute_precision
    CHECK (EXTRACT(SECOND FROM slot_start) = 0 AND EXTRACT(SECOND FROM slot_end) = 0
           AND slot_end < TIME '24:00') NOT VALID;
