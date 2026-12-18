package com.agenttrust.scheduling;

import java.time.LocalTime;
import java.util.*;

/** Half-hour slots on one working day. Busy lists are "HH:MM-HH:MM" ranges joined by commas. */
final class Slots {
    static final int STEP = 30;

    private Slots() {}

    record Range(LocalTime start, LocalTime end) {
        boolean overlaps(Range other) {
            return start.isBefore(other.end) && other.start.isBefore(end);
        }

        @Override
        public String toString() {
            return start + "-" + end;
        }
    }

    static LocalTime time(String value) {
        if (value == null || !value.matches("([01][0-9]|2[0-3]):[0-5][0-9]"))
            throw new IllegalArgumentException("Invalid minute");
        return LocalTime.parse(value);
    }

    static Range slot(Map<String, String> values) {
        return new Range(time(values.get("start")), time(values.get("end")));
    }

    static List<Range> parse(String busy) {
        if (busy == null) throw new IllegalArgumentException("Missing busy list");
        if (busy.isEmpty()) return List.of();
        var ranges = new ArrayList<Range>();
        for (String item : busy.split(",", -1)) {
            var parts = item.split("-", -1);
            if (parts.length != 2) throw new IllegalArgumentException("Malformed range");
            var range = new Range(time(parts[0]), time(parts[1]));
            if (!range.start().isBefore(range.end())) throw new IllegalArgumentException("Empty range");
            ranges.add(range);
        }
        return ranges;
    }

    static boolean free(Range slot, Collection<String> busyLists) {
        return busyLists.stream().flatMap(b -> parse(b).stream()).noneMatch(slot::overlaps);
    }

    /** Earliest grid slot of {@code minutes} inside the window that every busy list leaves free. */
    static Optional<Range> earliest(String windowStart, String windowEnd, int minutes, Collection<String> busyLists) {
        if (minutes != 30 && minutes != 60) throw new IllegalArgumentException("Invalid duration");
        var end = time(windowEnd);
        var busy = busyLists.stream().flatMap(b -> parse(b).stream()).toList();
        for (var start = time(windowStart);
                java.time.Duration.between(start, end).toMinutes() >= minutes;
                start = start.plusMinutes(STEP)) {
            var slot = new Range(start, start.plusMinutes(minutes));
            if (busy.stream().noneMatch(slot::overlaps)) return Optional.of(slot);
        }
        return Optional.empty();
    }
}
