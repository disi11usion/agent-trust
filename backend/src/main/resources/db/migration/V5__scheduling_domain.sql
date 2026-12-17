-- Second example domain. It adds its own scope checks and ledger table; the core tables are unchanged.

ALTER TABLE user_intents ADD CONSTRAINT scheduling_intent CHECK (domain_id <> 'scheduling-v1' OR (
    intent_type = 'BOOK_MEETING'
    AND limits ?& ARRAY['attendees', 'durationMinutes', 'windowStart', 'windowEnd']
    AND limits - ARRAY['attendees', 'durationMinutes', 'windowStart', 'windowEnd'] = '{}'::jsonb
    AND limits ->> 'attendees' ~ '^[a-z]{1,16}(,[a-z]{1,16}){1,3}$'
    AND limits ->> 'durationMinutes' IN ('30', '60')
    AND limits ->> 'windowStart' ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
    AND limits ->> 'windowEnd' ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
    AND limits ->> 'windowStart' < limits ->> 'windowEnd'));

ALTER TABLE authorizations ADD CONSTRAINT scheduling_authorization CHECK (domain_id <> 'scheduling-v1' OR (
    allowed_actions <@ ARRAY['LOOKUP', 'SCHEDULE', 'BOOK_MEETING']
    AND limits ?& ARRAY['attendees', 'durationMinutes', 'windowStart', 'windowEnd']
    AND limits - ARRAY['attendees', 'durationMinutes', 'windowStart', 'windowEnd'] = '{}'::jsonb));

-- The local ledger records successful bookings only, each tied to the ALLOW decision that permitted it.
CREATE TABLE meeting_bookings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL UNIQUE,
    event_id uuid NOT NULL,
    authorization_version integer NOT NULL,
    decision_id uuid NOT NULL,
    action text NOT NULL DEFAULT 'BOOK_MEETING' CHECK (action = 'BOOK_MEETING'),
    decision text NOT NULL DEFAULT 'ALLOW' CHECK (decision = 'ALLOW'),
    idempotency_key text NOT NULL UNIQUE CHECK (idempotency_key ~ '^[0-9a-f]{64}$'),
    attendees text NOT NULL CHECK (attendees ~ '^[a-z]{1,16}(,[a-z]{1,16}){1,3}$'),
    slot_start time NOT NULL,
    slot_end time NOT NULL,
    duration_minutes integer NOT NULL CHECK (duration_minutes IN (30, 60)),
    booked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (slot_end - slot_start = make_interval(mins => duration_minutes)),
    FOREIGN KEY (task_id, event_id, authorization_version)
        REFERENCES execution_events(task_id, id, authorization_version),
    FOREIGN KEY (task_id, decision_id, action, decision)
        REFERENCES policy_decisions(task_id, id, action, decision)
);
