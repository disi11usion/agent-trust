import { test, expect } from "vitest";
import { foldSteps } from "./foldSteps";
import type { EventReport } from "../../../shared/src/model";
import type { Node, Edge } from "@xyflow/react";

const ids = ["source", "request", "confirm", "basis", "receipt"];
const view = {
  events: [
    {
      id: "confirm",
      eventType: "RECONFIRM",
      mandate: { confirmedRequestEventId: "request" },
    },
    {
      id: "receipt",
      executionBinding: { requestEventId: "request", verdictEventId: "basis" },
    },
  ],
} as unknown as EventReport;
function graph() {
  const nodes: Node[] = ids.map((id, i) => ({
    id,
    position: { x: 0, y: i * 100 },
    data: {},
  }));
  const edges: Edge[] = ids
    .slice(1)
    .map((target, i) => ({ id: target, source: ids[i], target }));
  edges.push({ id: "query", source: "request", target: "basis" });
  return { nodes, edges };
}
test("a fold expands the exact bound receipt and leaves the report untouched", () => {
  const { nodes, edges } = graph();
  let opened = "";
  const folded = foldSteps(
    view,
    nodes,
    edges,
    new Set(),
    (id) => (opened = id),
  );
  expect(folded.nodes.map((n) => n.id)).toEqual(["source", "receipt"]);
  expect(folded.edges).toMatchObject([
    { source: "source", target: "receipt", data: { steps: 3 } },
  ]);
  const show = folded.edges[0].data!.expand as () => void;
  show();
  expect(opened).toBe("receipt");
  const full = foldSteps(view, nodes, edges, new Set([opened]), () => {});
  expect(full.nodes.map((n) => n.id)).toEqual(ids);
  expect(full.edges).toEqual(edges);
});
test.each([
  "current",
  "origin",
  "risk-node",
  "first-drift",
  "highlight",
  "branch",
])("never hide %s", (state) => {
  const { nodes, edges } = graph();
  nodes[1].className = state;
  expect(foldSteps(view, nodes, edges, new Set(), () => {}).nodes).toHaveLength(
    5,
  );
});
test("a second dependency cannot be lost to folding", () => {
  const { nodes, edges } = graph();
  edges.push({ id: "additional", source: "source", target: "basis" });
  expect(foldSteps(view, nodes, edges, new Set(), () => {}).edges).toEqual(
    edges,
  );
});
