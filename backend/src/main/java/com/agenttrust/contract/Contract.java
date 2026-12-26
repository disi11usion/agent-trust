package com.agenttrust.contract;

import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

public record Contract(String agentId, String reporter, Map<String, Action> actions, InputPolicy inputEvidence) {
    public record InputPolicy(String observer, boolean requireReceived, boolean requireObserved) {}

    public Contract(String agentId, String reporter, Map<String, Action> actions) {
        this(agentId, reporter, actions, new InputPolicy(null, false, false));
    }

    public static final int VERSION = 1;
    public static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    static final String ID = "[A-Za-z][A-Za-z0-9_-]{0,63}", NAME = "[A-Z][A-Z0-9_]{0,62}";

    public record Field(
            String type, String origin, List<String> from, boolean optional, boolean sensitive, boolean marked) {}

    public record Action(
            String name,
            String kind,
            Map<String, Field> output,
            List<JsonNode> accepts,
            String executes,
            int timeoutMs,
            int retry,
            String witness,
            List<String> errors) {
        public void validate(Map<String, String> values) {
            if (values.keySet().equals(Set.of("error"))) {
                require(values.get("error").matches(NAME) && (errors == null || errors.contains(values.get("error"))));
                return;
            }
            require(output.keySet().containsAll(values.keySet()));
            output.forEach((k, f) -> require(!values.containsKey(k) ? f.optional : valid(f.type, values.get(k))));
        }
    }

    public static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("Invalid contract data");
    }

    public static void keys(JsonNode n, String allowed) {
        require(n.isObject());
        var names = List.of(allowed.split(" "));
        for (String k : n.propertyNames()) require(k.startsWith("x-") || names.contains(k));
    }

    public static String word(JsonNode n, String key, String pattern) {
        var value = n.path(key);
        require(value.isString() && value.asString().matches(pattern));
        return value.asString();
    }

    static int number(JsonNode n, String key, int min, int max, int fallback) {
        if (!n.has(key)) return fallback;
        var value = n.get(key);
        require(value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= min && value.asInt() <= max);
        return value.asInt();
    }

    static boolean flag(JsonNode n, String k) {
        require(!n.has(k) || n.get(k).isBoolean());
        return n.path(k).asBoolean(false);
    }

    public static List<String> strings(JsonNode n, String regex) {
        require(n.isArray());
        var values = new ArrayList<String>();
        for (var item : n) {
            require(item.isString() && item.asString().matches(regex));
            values.add(item.asString());
        }
        return List.copyOf(values);
    }

    public static Contract parse(byte[] raw) {
        require(raw.length <= 16384);
        try {
            var n = JSON.readTree(raw);
            keys(n, "contractVersion agentId reporter actions inputEvidence");
            var policy = n.path("inputEvidence");
            if (n.has("inputEvidence")) keys(policy, "observer requireReceived requireObserved");
            var observer = policy.has("observer") ? word(policy, "observer", ID) : null;
            require(!flag(policy, "requireObserved") || observer != null);
            var input = new InputPolicy(observer, flag(policy, "requireReceived"), flag(policy, "requireObserved"));
            require(number(n, "contractVersion", VERSION, VERSION, 0) == VERSION);
            var actions = new TreeMap<String, Action>();
            var list = n.path("actions");
            require(list.isArray() && list.size() > 0 && list.size() <= 16);
            for (var item : list) {
                var a = action(item);
                require(actions.put(a.name, a) == null);
            }
            return new Contract(
                    word(n, "agentId", ID), word(n, "reporter", "self|adapter"), Map.copyOf(actions), input);
        } catch (RuntimeException bad) {
            throw new IllegalArgumentException("Invalid contract", bad);
        }
    }

    static Action action(JsonNode n) {
        keys(n, "name kind accepts executes output timeoutMs retry witness errors");
        String kind = word(n, "kind", "declare|query|decide|propose|execute");
        require(kind.equals("execute") == n.has("executes") && (!n.has("retry") || kind.equals("query")));
        var out = new TreeMap<String, Field>();
        var fields = n.path("output");
        if (!kind.equals("declare") || n.has("output")) {
            require(fields.isObject() && fields.size() <= 32);
            for (String key : fields.propertyNames()) {
                require(key.matches(ID) && !key.equals("error"));
                var f = fields.get(key);
                keys(f, "type origin from optional sensitive");
                var origin = f.has("origin")
                        ? word(f, "origin", "copied|selected|computed|witnessed|external|generated")
                        : "";
                require(!origin.isEmpty() || !kind.matches("propose|execute"));
                boolean linked = origin.matches("copied|selected|computed|witnessed");
                require(linked == f.has("from"));
                var from = linked ? strings(f.get("from"), ID + "\\." + ID) : List.<String>of();
                if (linked) require(!from.isEmpty() && (origin.equals("computed") || from.size() == 1));
                if (origin.equals("witnessed"))
                    require(from.getFirst().startsWith(word(n.path("witness"), "agent", ID) + "."));
                out.put(
                        key,
                        new Field(
                                word(f, "type", "text|integer|time|uuid"),
                                origin,
                                from,
                                flag(f, "optional"),
                                flag(f, "sensitive"),
                                f.has("sensitive")));
            }
            var done = new HashSet<String>();
            for (String key : out.keySet()) visit(key, out, new HashSet<>(), done);
        }
        List<JsonNode> accepts = null;
        if (n.has("accepts")) {
            require(n.get("accepts").isArray());
            accepts = new ArrayList<>();
            for (var x : n.get("accepts")) {
                keys(x, "action many outcome");
                word(x, "action", NAME);
                flag(x, "many");
                if (x.has("outcome")) word(x, "outcome", "success|failure");
                accepts.add(x);
            }
        }
        if (n.has("witness")) keys(n.get("witness"), "agent");
        return new Action(
                word(n, "name", NAME),
                kind,
                Map.copyOf(out),
                accepts,
                n.has("executes") ? word(n, "executes", NAME) : null,
                number(n, "timeoutMs", 500, 30000, 30000),
                number(n, "retry", 0, 1, 0),
                n.has("witness") ? word(n.get("witness"), "agent", ID) : null,
                n.has("errors") ? strings(n.get("errors"), NAME) : null);
    }

    static void visit(String key, Map<String, Field> out, Set<String> path, Set<String> done) {
        if (done.contains(key)) return;
        require(path.add(key) && out.containsKey(key));
        for (var ref : out.get(key).from) if (ref.startsWith("self.")) visit(ref.substring(5), out, path, done);
        path.remove(key);
        done.add(key);
    }

    public static boolean valid(String type, String value) {
        return value != null
                && switch (type) {
                    case "text" ->
                        value.codePointCount(0, value.length()) <= 2048
                                && value.codePoints().noneMatch(Character::isISOControl);
                    case "integer" -> value.matches("0|-?[1-9][0-9]{0,17}");
                    case "time" -> value.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]");
                    case "uuid" -> value.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");
                    default -> false;
                };
    }

    public static void compatible(Collection<Contract> contracts) {
        Map<String, String> seen = new HashMap<>();
        for (var c : contracts)
            for (var a : c.actions.values()) {
                require(seen.computeIfAbsent(a.name, k -> a.kind).equals(a.kind));
                a.output.forEach((key, f) -> require(
                        seen.computeIfAbsent(a.name + "." + key, k -> f.type).equals(f.type)));
            }
    }
}
