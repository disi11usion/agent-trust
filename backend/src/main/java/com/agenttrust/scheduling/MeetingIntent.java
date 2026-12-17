package com.agenttrust.scheduling;

import com.agenttrust.authorization.Intent;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The scheduling reading of a request: who must attend and for how long, within the fixed demo working day. */
record MeetingIntent(List<String> attendees, int durationMinutes) {
    static final String TYPE = "BOOK_MEETING";
    static final String WINDOW_START = "09:00";
    static final String WINDOW_END = "18:00";
    static final List<String> ACTIONS = List.of("LOOKUP", "SCHEDULE", "BOOK_MEETING");

    private static final Pattern TEMPLATE = Pattern.compile("为([a-z]{1,16}(?:,[a-z]{1,16}){1,3})预约一个(30|60)分钟会议");

    static MeetingIntent parse(String text) {
        var match = TEMPLATE.matcher(text);
        if (!match.matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported request");
        var attendees = List.of(match.group(1).split(","));
        if (new HashSet<>(attendees).size() != attendees.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate attendee");
        return new MeetingIntent(attendees, Integer.parseInt(match.group(2)));
    }

    Intent toIntent() {
        return new Intent(
                TYPE,
                ACTIONS,
                Map.of(
                        "attendees",
                        String.join(",", attendees),
                        "durationMinutes",
                        Integer.toString(durationMinutes),
                        "windowStart",
                        WINDOW_START,
                        "windowEnd",
                        WINDOW_END));
    }
}
