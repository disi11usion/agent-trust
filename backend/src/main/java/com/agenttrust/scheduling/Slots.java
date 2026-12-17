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

    static List<Range> parse(String busy) {
        if (busy == null) throw new IllegalArgumentException("Missing busy list");
        if (busy.isEmpty()) return List.of();
        var ranges = new ArrayList<Range>();
        for (String item : busy.split(",")) {
            var parts = item.split("-");
            if (parts.length != 2) throw new IllegalArgumentException("Malformed range");
            var range = new Range(LocalTime.parse(parts[0]), LocalTime.parse(parts[1]));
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
        var end = LocalTime.parse(windowEnd);
        for (var start = LocalTime.parse(windowStart);
                !start.plusMinutes(minutes).isAfter(end);
                start = start.plusMinutes(STEP)) {
            var slot = new Range(start, start.plusMinutes(minutes));
            if (free(slot, busyLists)) return Optional.of(slot);
        }
        return Optional.empty();
    }
}
