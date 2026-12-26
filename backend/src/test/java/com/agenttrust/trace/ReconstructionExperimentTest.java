package com.agenttrust.trace;

import static com.agenttrust.trace.BackwardTrace.*;
import static com.agenttrust.trace.BackwardTrace.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class ReconstructionExperimentTest {
    private final List<String> csv = new ArrayList<>(List.of("case,method,tp,fp,fn"));

    private static final class Graph {
        final Map<String, UUID> nodes = new LinkedHashMap<>();
        final List<Relation> links = new ArrayList<>();

        UUID node(String name) {
            return nodes.computeIfAbsent(name, _ -> new UUID(0, nodes.size() + 1));
        }

        void edge(String from, String to, Kind kind) {
            var edge = new Relation(node(from), node(to), kind);
            assertThat(edge.source()).isLessThan(edge.target());
            links.add(edge);
        }
        // Structural controls share a queue but do not consult the production traversal.
        Set<UUID> bfs(UUID focus, Predicate<Kind> allow) {
            var found = new HashSet<>(Set.of(focus));
            var queue = new ArrayDeque<>(found);
            while (!queue.isEmpty()) {
                var target = queue.remove();
                for (var link : links)
                    if (link.target().equals(target) && allow.test(link.kind()) && found.add(link.source()))
                        queue.add(link.source());
            }
            return found;
        }
    }

    private void measure(String group, Graph g, String focus, String... expected) {
        var f = g.node(focus);
        var truth = new HashSet<UUID>();
        for (String name : expected) truth.add(Objects.requireNonNull(g.nodes.get(name)));
        var parents = EnumSet.of(INVOCATION, RUN, AUTHORIZATION, REQUEST_CONTEXT, DELEGATION_PARENT, CREDENTIAL_USED);
        var spans = EnumSet.copyOf(parents);
        spans.addAll(List.of(DATA, DECISION, SELECTED, EXECUTION, QUERY, RETRY_OF, EXECUTION_BASIS, CONFIRMS));
        var actual = upstream(f, g.links);
        assertThat(actual).as(group).containsExactlyInAnyOrderElementsOf(truth);
        truth.remove(f);
        var methods = new LinkedHashMap<String, Set<UUID>>();
        methods.put("Temporal", new LinkedHashSet<>(new ArrayList<>(g.nodes.values()).subList(0, (int)
                        f.getLeastSignificantBits())));
        methods.put("Parent", g.bfs(f, parents::contains));
        methods.put("SpanLinks", g.bfs(f, spans::contains));
        methods.put("All", g.bfs(f, _ -> true));
        methods.put("Semantic", actual);
        methods.forEach((name, set) -> {
            set.remove(f);
            var tp = set.stream().filter(truth::contains).count();
            csv.add(group + "," + name + "," + tp + "," + (set.size() - tp) + "," + (truth.size() - tp));
        });
    }

    @Test
    void compare() throws Exception {
        for (int n = 1; n <= 3; n++)
            for (int v = 1; v <= n; v++)
                for (int mask = 0; mask < (1 << n); mask++)
                    for (String start : List.of("grant", "req", "receipt")) history(n, v, mask, start);
        assertThat(csv).hasSize(1 + 102 * 5);
        manual();
        var random = new Random(90421);
        for (int i = 0; i < 1200; i++) generated(random, i);
        assertThat(csv).hasSize(1 + 1308 * 5);
        Files.write(Path.of("target/reconstruction.csv"), csv);
    }

    private void history(int count, int v, int mask, String start) {
        var g = new Graph();
        g.node("root1");
        for (int n = 1; n <= count; n++) {
            if (n == 2) {
                g.edge("root1", "extra", REQUEST_CONTEXT);
                g.edge("extra", "pending", AUTHORIZATION);
            }
            if (n > 1) g.edge("root1", "root" + n, REQUEST_CONTEXT);
            g.edge("root" + n, "decl" + n, AUTHORIZATION);
            g.edge("decl" + n, "grant" + n, AUTHORIZATION);
            for (String x : List.of("seed", "a", "b", "other")) g.edge("grant" + n, x + n, RUN);
            for (String x : List.of("a", "b")) g.edge("seed" + n, x + n, DATA);
            g.edge("a" + n, "req" + n, DATA);
            if ((mask & (1 << (n - 1))) == 0) g.edge("b" + n, "req" + n, DATA);
            for (String x : List.of("first", "again")) {
                g.edge("grant" + n, x + n, AUTHORIZATION);
                g.edge("req" + n, x + n, CONFIRMS);
            }
            g.edge("again" + n, "basis" + n, RUN);
            g.edge("req" + n, "basis" + n, QUERY);
            g.edge("basis" + n, "receipt" + n, EXECUTION_BASIS);
            if (n < count) g.node("revoke" + n);
        }
        var expected = new ArrayList<>(List.of("root1", "root" + v, "decl" + v, "grant" + v));
        if (!start.equals("grant")) {
            expected.addAll(List.of("seed" + v, "a" + v, "req" + v));
            if ((mask & (1 << (v - 1))) == 0) expected.add("b" + v);
        }
        if (start.equals("receipt")) expected.addAll(List.of("again" + v, "basis" + v, "receipt" + v));
        measure("history-" + start, g, start + v, expected.toArray(String[]::new));
    }

    private void manual() {
        var g = new Graph();
        g.node("a");
        g.node("b");
        g.edge("a", "call", PROVIDED);
        g.edge("b", "call", PROVIDED);
        measure("provided", g, "call", "call");
        g.edge("call", "result", INVOCATION);
        g.edge("a", "result", DATA);
        g.edge("b", "result", UNUSED);
        measure("unused", g, "result", "call", "a", "result");
        g.links.removeLast();
        g.edge("b", "result", DATA);
        g.edge("a", "result", SELECTED);
        measure("selected", g, "result", "call", "a", "b", "result");
        g = new Graph();
        g.node("grant");
        g.node("req");
        g.edge("grant", "confirm", AUTHORIZATION);
        g.edge("req", "confirm", CONFIRMS);
        measure("confirm", g, "confirm", "grant", "req", "confirm");
        g.edge("confirm", "later", RUN);
        measure("reuse", g, "later", "grant", "confirm", "later");
        g = new Graph();
        for (int n = 1; n <= 3; n++) g.edge("req", "v" + n, QUERY);
        g.edge("v1", "receipt", EXECUTION_BASIS);
        measure("first", g, "receipt", "req", "v1", "receipt");
    }

    private void generated(Random r, int i) {
        var g = new Graph();
        var truth = new ArrayList<>(List.of("grant", "call", "result"));
        g.node("grant");
        int width = 2 + r.nextInt(11);
        for (int n = 0; n < width; n++) g.edge("grant", "quote" + n, RUN);
        String group = switch (i % 4) {
            case 0 -> {
                g.edge("grant", "team", DELEGATION_PARENT);
                g.edge("team", "left", DELEGATION_PARENT);
                g.edge("team", "right", DELEGATION_PARENT);
                g.edge("left", "call", CREDENTIAL_USED);
                truth.addAll(List.of("team", "left"));
                yield "delegation";
            }
            case 1 -> {
                g.edge("grant", "prior", RUN);
                g.edge("prior", "call", RETRY_OF);
                g.edge("grant", "call", RUN);
                truth.add("prior");
                yield "retry";
            }
            case 2 -> {
                g.edge("grant", "other", RUN);
                g.edge("grant", "confirm", AUTHORIZATION);
                g.edge("other", "confirm", CONFIRMS);
                g.edge("confirm", "call", RUN);
                truth.add("confirm");
                yield "reuse-run";
            }
            default -> {
                g.edge("grant", "call", RUN);
                yield "parallel";
            }
        };
        g.edge("call", "observation", INVOCATION);
        g.edge("quote0", "observation", CONTEXT_OBSERVED);
        g.edge("quote1", "observation", INPUT_RECEIVED);
        if (i % 8 == 3) {
            measure("visibility", g, "observation", "observation", "call", "grant");
            return;
        }
        g.edge("call", "result", INVOCATION);
        for (int n = 0; n < width; n++) {
            var id = "quote" + n;
            boolean used = r.nextBoolean();
            if (used) truth.add(id);
            g.edge(id, "call", PROVIDED);
            g.edge(id, "result", used ? DATA : UNUSED);
        }
        measure(group, g, "result", truth.toArray(String[]::new));
    }
}
