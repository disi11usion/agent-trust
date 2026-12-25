import { useSyncExternalStore } from "react";
import {
  BaseEdge,
  type EdgeProps,
  type Edge,
  type Node,
  Controls,
  ReactFlow,
  getSmoothStepPath,
} from "@xyflow/react";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { traceLayout } from "./traceLayout";

const narrow = () => window.matchMedia("(max-width: 580px)");
function resize(notify: () => void) {
  const query = narrow();
  query.addEventListener("change", notify);
  return () => query.removeEventListener("change", notify);
}

// Separate parallel attachments and route skip-level links around intervening rows.
function Dependency({
  sourceX,
  sourceY,
  targetX,
  targetY,
  markerEnd,
  data,
}: EdgeProps) {
  const lane = Number(data?.lane);
  const shift = lane ? 26 : Math.sign(targetX - sourceX) * 24;
  const a = sourceX + shift,
    b =
      targetX +
      (typeof data?.port === "number" ? data.port : lane ? shift : -shift);
  const [short] = getSmoothStepPath({
    sourceX: a,
    sourceY,
    targetX: b,
    targetY,
    centerY:
      typeof data?.port === "number"
        ? (sourceY + targetY) / 2 + Math.min(14, Math.abs(data.port) / 3) - 6
        : undefined,
    offset: 8,
    borderRadius: 6,
  });
  const x = sourceX + lane;
  const path = lane
    ? `M${a},${sourceY} v6 q0,6 6,6 H${x - 6} q6,0 6,6 V${targetY - 18} q0,6 -6,6 H${b + 6} q-6,0 -6,6 v6`
    : short;
  return <BaseEdge path={path} markerEnd={markerEnd} />;
}
const edgeTypes = { dependency: Dependency };

export function TraceCanvas({
  v,
  visible,
  picked,
  select,
}: {
  v: EventReport;
  visible: Evidence[];
  picked: string;
  select: (id: string) => void;
}) {
  const compact = useSyncExternalStore(resize, () => narrow().matches);
  const { nodes, edges, width, height } = traceLayout(
    v,
    visible,
    picked,
    compact ? 106 : 166,
  );
  for (const n of nodes)
    n.data.label = (
      <>
        <b>{String(n.data.title)}</b>
        <span>{String(n.data.subtitle)}</span>
      </>
    );
  return (
    <EvidenceCanvas
      nodes={nodes}
      edges={edges}
      width={width}
      height={height}
      select={select}
      label="反向追溯图"
    />
  );
}

export function EvidenceCanvas({
  nodes,
  edges,
  width,
  height,
  select,
  label,
}: {
  nodes: Node[];
  edges: Edge[];
  width: number;
  height: number;
  select: (id: string) => void;
  label: string;
}) {
  return (
    <div
      onKeyDownCapture={(e) => {
        const node = (e.target as HTMLElement).closest(".react-flow__node");
        if (node && (e.key === "Enter" || e.key === " ")) {
          e.preventDefault();
          e.stopPropagation();
          select(node.getAttribute("data-id")!);
        }
      }}
      className="diagram backward"
      style={{ height: Math.max(210, Math.min(1040, height + 32)) }}
    >
      <ReactFlow
        key={width + "/" + height}
        aria-label={label}
        edgeTypes={edgeTypes}
        ariaLabelConfig={{
          "controls.zoomIn.ariaLabel": "放大",
          "controls.zoomOut.ariaLabel": "缩小",
          "controls.fitView.ariaLabel": "适配画布",
        }}
        nodes={nodes}
        edges={edges}
        elementsSelectable={false}
        nodesFocusable
        nodesDraggable={false}
        nodesConnectable={false}
        zoomOnScroll={false}
        zoomOnDoubleClick={false}
        preventScrolling={false}
        minZoom={0.08}
        fitView
        fitViewOptions={{ padding: 0.025, maxZoom: 1 }}
        onNodeClick={(_, n) => select(n.id)}
      >
        <Controls
          showInteractive={false}
          fitViewOptions={{ padding: 0.025, maxZoom: 1 }}
        />
      </ReactFlow>
    </div>
  );
}
