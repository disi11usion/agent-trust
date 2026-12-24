package com.agenttrust.contract;

import static com.agenttrust.contract.Contract.*;

import java.util.*;
import tools.jackson.databind.JsonNode;

public final class Review {
    private Review() {}

    public record Source(String event, String action, Map<String, String> values) {}

    /** A contract reference can resolve to zero, one or several concrete field references. */
    public record Reference(String declared, String resolved) {}

    public record Finding(
            String field,
            String state,
            String expected,
            String actual,
            Map<String, String> sources,
            List<Reference> references) {}

    public static <T> List<T> diff(Collection<T> plan, Collection<T> actual) {
        var missing = new LinkedHashSet<>(plan);
        missing.removeAll(actual);
        return List.copyOf(missing);
    }

    public static boolean allowed(String type, String value, JsonNode limit) {
        if (!valid(type, value)) return false;
        if (limit.has("equals") && !limit.get("equals").asString().equals(value)) return false;
        if (limit.has("in")
                && limit.get("in").valueStream().noneMatch(v -> v.asString().equals(value))) return false;
        for (String key : List.of("min", "max"))
            if (limit.has(key)) {
                String bound = limit.get(key).asString();
                int cmp = type.equals("integer")
                        ? Long.compare(Long.parseLong(value), Long.parseLong(bound))
                        : value.compareTo(bound);
                if (key.equals("min") ? cmp < 0 : cmp > 0) return false;
            }
        return true;
    }

    public static List<Finding> check(
            Action action,
            Map<String, String> input,
            List<Source> used,
            String selected,
            Map<String, String> values,
            Map<String, String> witness) {
        action.validate(values);
        if (values.containsKey("error")) return List.of();
        boolean selects = values.keySet().stream()
                .anyMatch(k -> action.output().get(k).origin().equals("selected"));
        require(selects == (selected != null)
                && (selected == null || used.stream().anyMatch(s -> s.event.equals(selected))));
        var findings = new ArrayList<Finding>();
        for (String key : new TreeSet<>(values.keySet())) {
            var field = action.output().get(key);
            String origin = field.origin();
            var sources = new TreeMap<String, String>();
            var references = new LinkedHashSet<Reference>();
            boolean missing = false;
            // Preserve the signed list, but an identical declaration is one dependency.
            for (String ref : new LinkedHashSet<>(field.from())) {
                int dot = ref.indexOf('.');
                String name = ref.substring(0, dot), attr = ref.substring(dot + 1);
                if (origin.equals("witnessed") || name.equals("input") || name.equals("self")) {
                    var owner = origin.equals("witnessed") ? witness : name.equals("input") ? input : values;
                    references.add(new Reference(ref, ref));
                    sources.put(ref, owner.get(attr));
                } else {
                    boolean matched = false;
                    for (var source : used) {
                        if (!source.action.equals(name) || origin.equals("selected") && !source.event.equals(selected))
                            continue;
                        String resolved = source.event + "." + attr;
                        references.add(new Reference(ref, resolved));
                        sources.put(resolved, source.values.get(attr));
                        matched = true;
                    }
                    if (!matched) {
                        missing = true;
                        references.add(new Reference(ref, null));
                    }
                }
            }
            var value = values.get(key);
            String expected = sources.size() == 1 ? sources.firstEntry().getValue() : null;
            String state = origin.equals("external") ? "EXTERNAL_UNTRUSTED" : "DECLARED";
            if (missing || sources.containsValue(null)) state = "MISSING";
            else if (origin.matches("selected|copied|witnessed"))
                state = expected == null ? "MISSING" : value.equals(expected) ? "VERIFIED" : "PARAMETER_DRIFT";
            if (origin.equals("witnessed")) require(state.equals("VERIFIED"));
            findings.add(new Finding(key, state, expected, value, sources, List.copyOf(references)));
        }
        return findings;
    }
}
