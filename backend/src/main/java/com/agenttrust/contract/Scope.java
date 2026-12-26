package com.agenttrust.contract;

import static com.agenttrust.contract.Contract.*;

import java.util.*;
import tools.jackson.databind.JsonNode;

public record Scope(List<String> actions, JsonNode limits, List<String> reconfirm, JsonNode maxExecutions) {
    public static final int DEFAULT_CAP = 1;

    public static Field field(Collection<Contract> catalog, String ref, boolean restricted) {
        String[] parts = ref.split("\\.", -1);
        require(parts.length == 2);
        var fields = catalog.stream()
                .map(c -> c.actions().get(parts[0]))
                .filter(Objects::nonNull)
                .map(a -> a.output().get(parts[1]))
                .filter(Objects::nonNull)
                .toList();
        require(!fields.isEmpty() && (!restricted || fields.stream().noneMatch(Field::sensitive)));
        return fields.getFirst();
    }

    public static Scope read(JsonNode grant, Collection<Contract> catalog) {
        keys(grant, "actions limits reconfirm maxExecutions");
        var actions = strings(grant.path("actions"), NAME);
        var again = strings(grant.path("reconfirm"), NAME);
        require(actions.containsAll(again) && actions.size() == new HashSet<>(actions).size());
        var max = grant.path("maxExecutions");
        var limits = grant.path("limits");
        require(max.isObject() && limits.isObject() && actions.containsAll(max.propertyNames()));
        for (String name : actions) {
            require(catalog.stream()
                    .anyMatch(c -> c.actions().containsKey(name)
                            && c.actions().get(name).kind().equals("propose")));
            number(max, name, 1, Integer.MAX_VALUE, DEFAULT_CAP);
        }
        for (String key : limits.propertyNames()) {
            var type = field(catalog, key, true).type();
            require(actions.contains(key.split("\\.")[0]));
            var bound = limits.get(key);
            keys(bound, "equals in min max");
            require(!bound.isEmpty());
            for (String operator : bound.propertyNames()) {
                require(Set.of("equals", "in", "min", "max").contains(operator));
                if (operator.matches("min|max")) require(type.matches("time|integer"));
                var value = bound.get(operator);
                if (operator.equals("in")) require(value.isArray() && !value.isEmpty());
                for (var item : operator.equals("in") ? value.values() : List.of(value)) {
                    require((item.isString() || type.equals("integer") && item.isIntegralNumber())
                            && valid(type, item.asString()));
                }
            }
        }
        return new Scope(actions, limits, again, max);
    }

    public int cap(String name) {
        return maxExecutions.path(name).asInt(DEFAULT_CAP);
    }

    public boolean allows(Action action, Map<String, String> values) {
        for (String key : limits.propertyNames())
            if (key.startsWith(action.name() + ".")) {
                String field = key.substring(action.name().length() + 1);
                if (!action.output().containsKey(field)
                        || !Review.allowed(action.output().get(field).type(), values.get(field), limits.get(key)))
                    return false;
            }
        return true;
    }
    // A changed predicate without a provable subset requires fresh consent.
    public boolean expands(Scope prior) {
        for (String name : actions)
            if (!prior.actions.contains(name)
                    || cap(name) > prior.cap(name)
                    || prior.reconfirm.contains(name) && !reconfirm.contains(name)) return true;
        for (String key : prior.limits.propertyNames()) {
            if (!actions.contains(key.split("\\.")[0])) continue;
            var old = prior.limits.get(key);
            var next = limits.path(key);
            for (String op : old.propertyNames()) {
                var before = old.get(op);
                var after = next.path(op);
                if (before.equals(after)) continue;
                if (after.isMissingNode()) return true;
                if (op.equals("in") && before.values().containsAll(after.values())) continue;
                if (!op.matches("min|max")) return true;
                int cmp = before.asString().contains(":")
                        ? before.asString().compareTo(after.asString())
                        : Long.compare(Long.parseLong(before.asString()), Long.parseLong(after.asString()));
                if (op.equals("min") ? cmp > 0 : cmp < 0) return true;
            }
        }
        return false;
    }
}
