import { Position, ReactFlow, type Edge, type Node } from "@xyflow/react";
import type { Place, Step } from "./story";

const places: Record<Place, { name: string; x: number; row: number }> = {
  you: { name: "你", x: 0, row: 0 },
  plan: { name: "规划", x: 0, row: 1 },
  A: { name: "询价 A", x: -138, row: 2 },
  B: { name: "询价 B", x: 0, row: 2 },
  C: { name: "询价 C", x: 138, row: 2 },
  compare: { name: "比价", x: 0, row: 3 },
  order: { name: "下单", x: 0, row: 4 },
  shop: { name: "商户", x: 0, row: 5 },
  pay: { name: "付款", x: 0, row: 6 },
  paid: { name: "商户", x: 0, row: 7 },
};
const links: [Place, Place][] = [
  ["you", "plan"],
  ["plan", "A"],
  ["plan", "B"],
  ["plan", "C"],
  ["A", "compare"],
  ["B", "compare"],
  ["C", "compare"],
  ["compare", "order"],
  ["order", "shop"],
  ["shop", "pay"],
  ["pay", "paid"],
];
const GAP = 84;

/** A fixed overview of who acted. The workbench draws the full evidence graph. */
export default function StoryFlow({
  steps,
  current,
  select,
}: {
  steps: Step[];
  current: number;
  select: (index: number) => void;
}) {
  const seen = steps.slice(0, current + 1);
  const latest = (place: string) => seen.findLast((s) => s.place === place);
  // Payment only appears in runs that reached it. Earlier stages are always outlined.
  const shown = (Object.keys(places) as Place[]).filter(
    (p) => places[p].row < 6 || steps.some((s) => s.place === p),
  );
  const compared = latest("compare");
  const skipped = (p: Place) =>
    places[p].row === 2 && !!compared && !compared.inputs?.includes(p);
  const nodes: Node[] = shown.map((p) => {
    const step = latest(p);
    const { name, x, row } = places[p];
    const status = step ? (step.value ?? "已完成") : "尚未发生";
    return {
      id: p,
      ariaRole: "button",
      ariaLabel: `${name}，${status}`,
      position: { x, y: row * GAP },
      sourcePosition: Position.Bottom,
      targetPosition: Position.Top,
      className: [
        "stage",
        step ? "done" : "",
        step?.bad ? "bad" : skipped(p) ? "skipped" : "",
        steps[current].place === p ? "current" : "",
      ].join(" "),
      data: {
        label: (
          <>
            <b>{name}</b>
            {step?.value && <span>{step.value}</span>}
          </>
        ),
      },
    };
  });
  const edges: Edge[] = links
    .filter(([, to]) => shown.includes(to))
    .map(([from, to]) => ({
      id: from + to,
      source: from,
      target: to,
      focusable: false,
      className:
        to === "compare" && skipped(from) ? "cut" : latest(to) ? "done" : "",
    }));
  function open(place?: string | null) {
    const index = steps.findLastIndex((s) => s.place === place);
    if (index >= 0) select(index);
  }
  const rows = Math.max(...shown.map((p) => places[p].row)) + 1;
  return (
    <div
      className="story-flow"
      // Shrink with the drawing on narrow screens instead of leaving blank space.
      style={{ aspectRatio: `404 / ${rows * GAP}`, maxHeight: rows * GAP }}
    >
      <ReactFlow
        key={rows}
        nodes={nodes}
        edges={edges}
        fitView
        fitViewOptions={{ padding: 0.02, maxZoom: 1.1 }}
        minZoom={0.4}
        nodesDraggable={false}
        nodesConnectable={false}
        panOnDrag={false}
        zoomOnScroll={false}
        zoomOnPinch={false}
        zoomOnDoubleClick={false}
        preventScrolling={false}
        onNodeClick={(_, node) => open(node.id)}
        onKeyDown={(event) => {
          if (event.key !== "Enter" && event.key !== " ") return;
          const node = (event.target as HTMLElement).closest(
            ".react-flow__node",
          );
          if (!node) return;
          event.preventDefault();
          open(node.getAttribute("data-id"));
        }}
      />
    </div>
  );
}
