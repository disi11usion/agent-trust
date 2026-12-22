package com.agenttrust.scheduling;

import com.agenttrust.runtime.QueryTool;
import com.agenttrust.scheduling.SchedulingAgents.*;
import java.util.Map;

record MockCalendar(SchedulingService.Scenario inputs) implements QueryTool<Lookup, Availability> {
    /** Deterministic demo calendars. Unknown attendees are free all day. */
    static final Map<String, String> CALENDAR = Map.of(
            "ann", "09:00-10:00,13:00-14:00",
            "bob", "09:30-11:00",
            "cai", "11:00-12:00");

    @Override
    public Availability invoke(Lookup q) {
        return new Availability(
                q,
                switch (inputs) {
                    case NO_COMMON_SLOT -> "09:00-18:00";
                    case INVALID_CALENDAR -> "09:00-10:00,";
                    default -> CALENDAR.getOrDefault(q.attendee(), "");
                });
    }
}
