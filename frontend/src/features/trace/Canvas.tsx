import { useState, useEffect } from "react";
import {
  Background,
  BaseEdge,
  type EdgeProps,
  Controls,
  MarkerType,
  ReactFlow,
  useReactFlow,
  useNodesInitialized,
  Position,
} from "@xyflow/react";
import { AlertTriangle, GitBranch, ShieldX } from "lucide-react";
import { layout, project, type Graph, type Review } from "../../lib/model";
import { actorIcon } from "./actors";
function RoutedEdge({
  sourceX,
  sourceY,
  targetX,
  targetY,
  style,
  markerEnd,
  data,
}: EdgeProps) {
  const outside = Number(data?.outside);
  const path = `M ${sourceX} ${sourceY} V ${sourceY + 12} H ${outside} V ${targetY - 12} H ${targetX} V ${targetY}`;
  return <BaseEdge path={path} style={style} markerEnd={markerEnd} />;
}
const edgeTypes = { routed: RoutedEdge };

const mobile = window.matchMedia("(max-width:660px)");
const shortNames: Record<string, string> = {
  User: "用户",
  PlannerAgent: "规划",
  ComparisonAgent: "比价",
  OrderAgent: "下单",
  PaymentAgent: "付款",
  SchedulerAgent: "排期",
  BookingAgent: "预订",
  Gateway: "网关",
};
function Center({ id }: { id?: string }) {
  const { getNode, setCenter } = useReactFlow();
  const ready = useNodesInitialized();
  useEffect(() => {
    const node = id && ready && getNode(id);
    if (node)
      void setCenter(
        node.position.x + (node.measured?.width ?? 0) / 2,
        node.position.y + 32,
        { zoom: 1, duration: 200 },
      );
  }, [id, ready, getNode, setCenter]);
  return null;
}
export default function Canvas({
  graph,
  review,
  view,
  select,
  selected,
  expanded,
  path,
}: {
  graph: Graph;
  review?: Review;
  view: string;
  select: (id: string) => void;
  selected?: string;
  expanded: boolean;
  path?: string[];
}) {
  const [compact, setCompact] = useState(mobile.matches);
  useEffect(() => {
    const update = () => setCompact(mobile.matches);
    mobile.addEventListener("change", update);
    return () => mobile.removeEventListener("change", update);
  }, []);
  const plotted = layout(project(graph, review, view), expanded, compact);
  const nodes = plotted.nodes.map(({ id, events, x, y }) => {
    const focus =
      events.find(
        (e) => e.id === review?.historicalAssessment.firstDeviation,
      ) ?? events.at(-1)!;
    const side = events.every((e) =>
      review?.report.sideBranches.includes(e.id),
    );
    const failed = events.some((e) => e.status === "FAILED");
    const denied =
      focus.output.decision === "DENY" ||
      focus.id === review?.historicalAssessment.firstDeviation;
    const amount = focus.output.amountMinor;
    const decision =
      focus.output.decision === "REQUIRE_APPROVAL"
        ? "待确认"
        : focus.output.decision;
    const Icon = denied
      ? ShieldX
      : side
        ? GitBranch
        : failed
          ? AlertTriangle
          : actorIcon(focus.agentId);
    const meta =
      focus.id === review?.historicalAssessment.firstDeviation
        ? "首次偏移"
        : side
          ? "旁支"
          : failed
            ? "含失败"
            : events.length === 1
              ? "#" + focus.eventNo
              : events.length + " 项";
    return {
      id,
      ariaLabel: [focus.agentId, focus.eventType, meta].join(" "),
      position: { x, y },
      targetPosition: Position.Top,
      sourcePosition: Position.Bottom,
      className: [
        denied ? "denied" : side ? "side" : failed ? "failed" : "",
        events.some((e) => path?.includes(e.id)) ? "traced" : "",
        events.some((e) => e.id === selected) ? "picked" : "",
      ].join(" "),
      data: {
        id: focus.id,
        label: (
          <div className="nodebody">
            <Icon size={19} />
            <div>
              <b>
                {compact
                  ? (shortNames[focus.agentId] ??
                    focus.agentId
                      .replace("SearchAgent-", "搜索 ")
                      .replace("CalendarAgent-", "日程 "))
                  : focus.agentId}
              </b>
              <span>
                {(!compact || (!amount && !focus.output.decision)) &&
                  focus.eventType}{" "}
                {amount ? "¥" + Number(amount) / 100 : decision}
              </span>
            </div>
            {(!compact || amount || focus.output.decision) && (
              <small>{meta}</small>
            )}
          </div>
        ),
      },
    };
  });
  const heights = new Map(plotted.nodes.map((n) => [n.id, n.y]));
  const left = Math.min(...plotted.nodes.map((n) => n.x)) - 18;
  const right =
    Math.max(...plotted.nodes.map((n) => n.x)) + (compact ? 119 : 234);
  const highlighted = (l: { source: string; target: string; kind: string }) =>
    l.kind === "DATA" && path?.includes(l.source) && path.includes(l.target);
  const edges = plotted.links.map((l, i) => ({
    id: String(i),
    source: l.source,
    target: l.target,
    type:
      heights.get(l.target)! - heights.get(l.source)! > (compact ? 76 : 94)
        ? "routed"
        : "smoothstep",
    data: { outside: l.kind === "AUTHORIZATION" ? left : right },
    style: {
      strokeWidth: highlighted(l) ? 3 : 1,
      stroke: highlighted(l)
        ? "var(--accent)"
        : l.kind === "AUTHORIZATION"
          ? "#9286d9"
          : "#8299b4",
      strokeDasharray: l.kind === "AUTHORIZATION" ? "4 5" : "",
    },
    markerEnd: { type: MarkerType.ArrowClosed, color: "#8299b4" },
  }));
  if (!nodes.length) return <div className="empty">当前视图没有相关事件</div>;
  return (
    <ReactFlow
      key={view + expanded + nodes.length + compact}
      edgeTypes={edgeTypes}
      nodes={nodes}
      edges={edges}
      fitView
      fitViewOptions={{
        padding: compact
          ? { bottom: "48px", top: "12px", left: "20px", right: "20px" }
          : 0.09,
        maxZoom: 1.25,
      }}
      minZoom={0.24}
      preventScrolling={!compact}
      nodesDraggable={false}
      onKeyDown={(event) => {
        if (event.key !== "Enter" && event.key !== " ") return;
        const id = (event.target as HTMLElement)
          .closest(".react-flow__node")
          ?.getAttribute("data-id");
        const match = nodes.find((n) => n.id === id);
        if (match) select(match.data.id);
      }}
      nodesConnectable={false}
      onNodeClick={(_, node) => select(node.data.id)}
    >
      <Center id={expanded ? selected : undefined} />
      <Background gap={18} color="#c6d2e1" />
      <Controls orientation="horizontal" showInteractive={false} />
    </ReactFlow>
  );
}
