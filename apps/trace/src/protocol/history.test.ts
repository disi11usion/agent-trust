import { expect, test } from "vitest";
import { history } from "./historyFixture";
import { groups } from "./traceGroups";
import { traceLayout } from "./traceLayout";
import { unusedPeers } from "./steps";

test.each([
  [1, 1],
  [2, 1],
  [2, 2],
  [3, 1],
  [3, 3],
])("grants in %i rounds from v%i", (count, n) => {
  const { v, main } = history(count, n);
  for (const visible of [main, v.events, main]) {
    for (const detailed of [false, true, false]) {
      const { owner, nodes } = groups(v, visible, detailed);
      const graph = traceLayout(v, visible, v.currentEventId, 162, detailed);
      const byId = new Map(graph.nodes.map((node) => [node.id, node]));
      expect(owner.get("grant" + n)).toBe("grant" + n);
      for (const e of visible) {
        expect(byId.has(owner.get(e.id)!)).toBe(true);
        if (
          e.eventType === "AUTHORIZE" ||
          e.eventType === "RECONFIRM" ||
          e.id === "pending"
        )
          expect(owner.get(e.id)).toBe(e.id);
      }
      expect(nodes.size).toBe(byId.size);
      for (const node of graph.nodes)
        expect(Number.isFinite(node.position.x + node.position.y)).toBe(true);
      for (const edge of graph.edges) {
        expect(byId.get(edge.source)!.position.y).toBeLessThan(
          byId.get(edge.target)!.position.y,
        );
      }
      expect(graph.edges).toContainEqual(
        expect.objectContaining({ source: "grant" + n, target: "seed" + n }),
      );
      expect(graph.edges).toContainEqual(
        expect.objectContaining({
          source: "again" + n,
          target: owner.get("basis" + n),
        }),
      );
      expect(graph.edges).toContainEqual(
        expect.objectContaining({
          source: "basis" + n,
          target: "receipt" + n,
        }),
      );
    }
  }
});

test.each([
  [1, 1, [1]],
  [2, 1, [1]],
  [2, 1, [2]],
  [2, 2, [2]],
  [3, 1, [1, 2, 3]],
  [3, 3, [1, 2, 3]],
] as const)(
  "historical peers in %i rounds from v%i, unused in %j",
  (count, n, unused) => {
    const { v, main } = history(count, n, [...unused]);
    const peers = unusedPeers(v, main);
    const expected = unused.some((i) => i === n) ? ["b" + n] : [];
    expect(peers.map((e) => e.id)).toEqual(expected);
    for (const visible of [
      v.events.filter((e) => main.includes(e) || peers.includes(e)),
      v.events,
    ]) {
      const graph = traceLayout(v, visible, v.currentEventId);
      expect(
        graph.nodes
          .filter(
            (e) => e.id.startsWith("b") && e.className?.includes("unused"),
          )
          .map((e) => e.id),
      ).toEqual(expected);
    }
  },
);

test("a local omission is not a global label or an ancestor", () => {
  const { v, main } = history(2, 1, []);
  v.backwardTrace.relations.push(
    { source: "other1", target: "req1", kind: "UNUSED" },
    { source: "a1", target: "receipt1", kind: "UNUSED" },
    { source: "other1", target: "first1", kind: "DATA" },
  );
  expect(unusedPeers(v, main).map((e) => e.id)).toEqual(["other1"]);
  const graph = traceLayout(v, v.events, v.currentEventId);
  expect(graph.nodes.find((n) => n.id === "a1")!.className).not.toContain(
    "unused",
  );
  expect(graph.nodes.find((n) => n.id === "other1")!.data.subtitle).toContain(
    "提供但未用",
  );
  expect(v.backwardTrace.ancestorEventIds).not.toContain("other1");
});

test("an ungranted declaration does not borrow a grant", () => {
  const { v } = history(2, 0, [2], "pending");
  expect(
    unusedPeers(
      v,
      v.events.filter((e) => e.id === "pending"),
    ),
  ).toEqual([]);
  expect(groups(v, v.events, false).owner.get("grant2")).toBe("grant2");
  expect(
    traceLayout(v, v.events, "pending").nodes.some((n) =>
      n.className?.includes("unused"),
    ),
  ).toBe(false);
});

test("a late receipt keeps its grant after revocation and a newer round", () => {
  const { v } = history(2, 1);
  const receipt = v.events.splice(
    v.events.findIndex((e) => e.id === "receipt1"),
    1,
  )[0];
  v.events.push({ ...receipt, afterRevocation: true });
  v.authorizationHistory[1].revocationEventId = "revoked";
  const graph = traceLayout(v, v.events, receipt.id);
  expect(graph.edges).toContainEqual(
    expect.objectContaining({ source: "basis1", target: "receipt1" }),
  );
  expect(
    graph.edges.some((e) => e.source === "basis2" && e.target === "receipt1"),
  ).toBe(false);
  expect(graph.nodes.find((n) => n.id === "b1")!.data.subtitle).toContain(
    "未引用",
  );
});

test.each(["grant1", "grant2", "req1", "req2"])(
  "changing focus to %s preserves the signed owner",
  (focus) => {
    const n = Number(focus.at(-1));
    const { v } = history(2, n, [1, 2], focus);
    const { owner } = groups(v, v.events, false);
    expect(owner.get(focus)).toBe(focus);
    expect(owner.get("decl" + n)).toBe("grant" + n);
    expect(owner.get("root1")).toBe("root1");
    expect(owner.get("root2")).toBe("grant2");
    expect(
      traceLayout(v, v.events, focus)
        .nodes.filter((e) => e.className?.includes("origin"))
        .map((e) => e.id),
    ).toEqual([focus]);
  },
);

test("offered side inputs cannot replace grant or signed basis edges", () => {
  const { v } = history(2, 2);
  v.backwardTrace.relations.push(
    { source: "grant2", target: "other2", kind: "RUN" },
    { source: "other2", target: "req2", kind: "PROVIDED" },
    { source: "grant2", target: "req2", kind: "RUN" },
    { source: "basis2", target: "receipt2", kind: "UNUSED" },
    { source: "other2", target: "receipt2", kind: "UNUSED" },
  );
  const { edges } = traceLayout(v, v.events, v.currentEventId);
  expect(edges).toContainEqual(
    expect.objectContaining({
      source: "grant2",
      target: "seed2",
      className: "grant",
    }),
  );
  expect(edges).toContainEqual(
    expect.objectContaining({
      source: "basis2",
      target: "receipt2",
      className: "basis",
    }),
  );
  expect(edges).toContainEqual(
    expect.objectContaining({
      source: "other2",
      target: "req2",
      className: expect.stringContaining("offered"),
    }),
  );
});
