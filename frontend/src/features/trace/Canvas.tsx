import { useState, useEffect } from "react";
import {
  Background,
  Controls,
  ReactFlow,
  useReactFlow,
  useNodesInitialized,
  Position,
} from "@xyflow/react";
import { AlertTriangle, GitBranch, ShieldX } from "lucide-react";
import type { Graph, Review } from "../../lib/model";
import { layout, project } from "../../lib/graph";
import { edgeTypes, routeEdges, EdgeLegend } from "./FlowEdges";
import { actorIcon } from "./actors";
const mobile = window.matchMedia("(max-width:660px)");
const shortNames: Record<string, string> = {
  User: "用户",
  PlannerAgent: "任务规划",
  ComparisonAgent: "比价决策",
  OrderAgent: "下单",
  PaymentAgent: "付款",
  SchedulerAgent: "排期决策",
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
        {
          zoom: 1,
          duration: window.matchMedia("(prefers-reduced-motion: reduce)")
            .matches
            ? 0
            : 200,
        },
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
    // Show the first deviation even when its delegation is collapsed.
    const focus =
      events.find(
        (e) => e.id === review?.historicalAssessment?.firstDeviation,
      ) ?? events.at(-1)!;
    const side = events.every((e) =>
      review?.report.sideBranches.includes(e.id),
    );
    const failed = events.some((e) => e.status === "FAILED");
    const denied =
      focus.output.decision === "DENY" ||
      focus.id === review?.historicalAssessment?.firstDeviation;
    const name =
      focus.eventType === "ROOT"
        ? "用户请求"
        : focus.eventType === "AUTHORIZE"
          ? "确认授权"
          : (shortNames[focus.agentId] ??
            focus.agentId
              .replace("SearchAgent-", "商户 ")
              .replace("CalendarAgent-", "日程 "));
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
      focus.id === review?.historicalAssessment?.firstDeviation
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
        focus.agentId === "User" ? "user-node" : "",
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
              <b>{name}</b>
              <span>
                {!compact && <>{focus.eventType} </>}
                {amount
                  ? "¥" + Number(amount) / 100
                  : (decision ??
                    focus.output.start ??
                    (compact ? focus.eventType : ""))}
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
  const edges = routeEdges(plotted, compact, path);
  if (!nodes.length) return <div className="empty">当前视图没有相关事件</div>;
  return (
    <>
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
        <Background gap={20} color="var(--edge-grid)" />
        <Controls orientation="horizontal" showInteractive={false} />
      </ReactFlow>
      <EdgeLegend plotted={plotted} />
    </>
  );
}
