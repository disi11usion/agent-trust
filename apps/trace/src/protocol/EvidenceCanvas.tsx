import { createPortal } from "react-dom";
import { useEffect, useRef } from "react";
import {
  useStore,
  useReactFlow,
  useNodesInitialized,
  EdgeLabelRenderer,
  BaseEdge,
  type EdgeProps,
  type Edge,
  type Node,
  Controls,
  ReactFlow,
  getSmoothStepPath,
} from "@xyflow/react";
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
  const shift = data?.steps ? 0 : lane ? 26 : Math.sign(targetX - sourceX) * 24;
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
  return (
    <>
      <BaseEdge path={path} markerEnd={markerEnd} />
      {typeof data?.steps === "number" && typeof data.expand === "function" && (
        <EdgeLabelRenderer>
          <button
            className="expand-steps nodrag nopan"
            style={{ left: a + 12, top: (sourceY + targetY) / 2 }}
            onClick={() => data.expand instanceof Function && data.expand()}
            aria-label={"展开 " + data.steps + " 步"}
          >
            ＋ {data.steps} 步
          </button>
        </EdgeLabelRenderer>
      )}
    </>
  );
}
const edgeTypes = { dependency: Dependency };

// Refit after a layout change without discarding the canvas or a user's zoom.
function Zoom() {
  const zoom = useStore((s) => s.transform[2]);
  return <span className="zoom-percent">{Math.round(zoom * 100)}%</span>;
}
function ResizeTrace({
  size,
  manual,
}: {
  size: string;
  manual: { current: boolean };
}) {
  const { fitView, getZoom } = useReactFlow();
  const ready = useNodesInitialized();
  const bounds = useStore((s) => s.width + "/" + s.height);
  size += bounds;
  const last = useRef(size);
  useEffect(() => {
    if (!ready || last.current === size) return;
    last.current = size;
    const zoom = getZoom();
    void fitView({
      padding: 0.025,
      maxZoom: manual.current ? zoom : 1,
      minZoom: manual.current ? zoom : 0.08,
    });
  }, [ready, size, fitView, getZoom, manual]);
  return null;
}

export function EvidenceCanvas({
  nodes,
  edges,
  width,
  height,
  select,
  label,
  controls,
  persistent = false,
}: {
  nodes: Node[];
  edges: Edge[];
  width: number;
  height: number;
  select: (id: string) => void;
  label: string;
  controls?: HTMLDivElement | null;
  persistent?: boolean;
}) {
  const manual = useRef(false);
  const size = width + "/" + height;
  const bar = (
    <Controls
      onZoomIn={() => {
        manual.current = true;
      }}
      onZoomOut={() => {
        manual.current = true;
      }}
      onFitView={() => {
        manual.current = false;
      }}
      showInteractive={false}
      fitViewOptions={{ padding: 0.025, maxZoom: 1 }}
    >
      {persistent && <Zoom />}
    </Controls>
  );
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
      style={
        persistent
          ? { height: "100%", minHeight: Math.max(210, (height - 30) * 0.8) }
          : { height: Math.max(210, height + 32) }
      }
    >
      <ReactFlow
        key={persistent ? "trace" : size}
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
        autoPanOnNodeFocus={!persistent}
        zoomOnDoubleClick={false}
        preventScrolling={false}
        minZoom={0.08}
        fitView
        fitViewOptions={{ padding: 0.025, maxZoom: 1 }}
        onNodeClick={(_, n) => select(n.id)}
      >
        {persistent && <ResizeTrace size={size} manual={manual} />}
        {controls ? createPortal(bar, controls) : bar}
      </ReactFlow>
    </div>
  );
}
