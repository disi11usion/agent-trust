import { expect, test } from "vitest";
import {
  fieldUrl,
  indexFields,
  type FieldEdge,
} from "../../../shared/src/fieldGraph";
import type { View } from "../../../shared/src/model";

function fixture() {
  const names = ["base", "left", "right", "final"];
  const pairs = [
    ["base", "left"],
    ["base", "right"],
    ["right", "final"],
    ["left", "final"],
  ];
  return {
    events: [
      {
        id: "event",
        authorizationVersion: 1,
        lineage: names.map((field) => ({
          field,
          actual: "value",
          sensitive: field === "base",
        })),
      },
    ],
    fieldGraph: {
      nodes: names.map((id) => ({
        id,
        field: id,
        eventId: "event",
        position: "OUTPUT",
        value: null,
        sensitive: false,
      })),
      edges: pairs.map(([source, target]) => ({
        source,
        target,
        kind: "COMPUTED_FROM",
      })),
      issues: [
        {
          target: "base",
          reason: "MISSING_PARAMETER",
          reference: "input.missing",
        },
      ],
    },
  } as unknown as View;
}
test("one shared field, four edges and the original issue survive a diamond", () => {
  const view = fixture();
  for (const reverse of [false, true]) {
    if (reverse) {
      view.fieldGraph.nodes.reverse();
      view.events[0].lineage!.reverse();
    }
    const graph = indexFields(view)!("event", "final")!;
    expect(graph.items.size).toBe(4);
    expect([...graph.items.values()].flatMap((n) => n.inputs)).toHaveLength(4);
    expect(graph.levels.get("base")).toBe(2);
    expect(graph.items.get("base")?.value).toBeNull();
    expect(graph.issues.map((i) => i.reference)).toEqual(["input.missing"]);
  }
});
test("unknown roots, malformed references and cycles do not render partial paths", () => {
  const view = fixture();
  expect(indexFields(view)!("event", "absent")).toBeUndefined();
  expect(indexFields(view)!("another", "final")).toBeUndefined();
  view.fieldGraph.edges.push({ source: "final", target: "left" } as FieldEdge);
  expect(indexFields(view)!("event", "final")).toBeUndefined();
  view.fieldGraph.edges.push({
    source: "foreign",
    target: "final",
  } as FieldEdge);
  expect(indexFields(view)).toBeUndefined();
});

test("field links open the trace app directly and preserve the focus", () => {
  const url = fieldUrl(
    { ...fixture(), taskId: "task" },
    "receipt",
    "offer",
    "amountMinor",
  );
  expect(url).toBe(
    "/trace/task?event=receipt&fieldEvent=offer&field=amountMinor",
  );
});
