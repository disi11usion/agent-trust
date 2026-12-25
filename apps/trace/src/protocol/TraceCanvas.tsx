import { following } from "./steps";
import { typeText } from "./Evidence";
import { actionName, agentName } from "../../../shared/src/words";
import { MarkerType } from "@xyflow/react";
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
  detailed,
  highlight,
}: {
  detailed: boolean;
  highlight: Set<string>;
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
    compact ? 108 : 162,
    detailed,
    highlight,
  );
  for (const n of nodes) {
    const group = n.data.group as Evidence[];
    const records = group;
    n.data.label = (
      <>
        <b>{String(n.data.title)}</b>
        <span>{String(n.data.subtitle)}</span>
        {detailed &&
          records.map((x) => (
            <button
              key={x.id}
              className="record-link nodrag"
              aria-current={x.id === v.currentEventId ? "step" : undefined}
              onClick={(event) => {
                event.stopPropagation();
                select(x.id);
              }}
            >
              #{x.eventNo} {typeText(x.eventType)}
            </button>
          ))}
      </>
    );
  }
  const preview = following(v).filter((id) => !nodes.some((n) => n.id === id));
  if (
    !v.revoked &&
    v.proposals.some((p) => p.id === v.currentEventId && p.canConfirm)
  )
    preview.push("waiting");
  const step = compact ? 108 : 162;
  preview.forEach((id, i) => {
    const next = v.events.find((e) => e.id === id);
    const title = next
      ? "#" +
        next.eventNo +
        " " +
        (next.eventType === "EXEC_RESULT"
          ? actionName(next.action)
          : next.content
            ? agentName(next.agentId)
            : typeText(next.eventType))
      : "等业务端确认";
    nodes.push({
      id,
      className: id === picked ? "next current" : "next",
      position: { x: (i - (preview.length - 1) / 2) * step, y: height },
      focusable: !!next,
      ariaLabel: title,
      data: { label: <>{title}</> },
    });
    edges.push({
      id: "next" + id,
      source: v.currentEventId,
      target: id,
      type: "dependency",
      focusable: false,
      className: "next",
      markerEnd: { type: MarkerType.ArrowClosed },
    });
  });
  return (
    <EvidenceCanvas
      nodes={nodes}
      edges={edges}
      width={width}
      height={height + (preview.length ? 86 : 0)}
      select={(id) => {
        if (id !== "waiting") select(id);
      }}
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
        if (
          !(e.target as HTMLElement).closest("button") &&
          node &&
          (e.key === "Enter" || e.key === " ")
        ) {
          e.preventDefault();
          e.stopPropagation();
          select(node.getAttribute("data-id")!);
        }
      }}
      className="diagram backward"
      style={{ height: Math.max(210, height + 32) }}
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
