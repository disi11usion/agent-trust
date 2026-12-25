import { MarkerType, type Node, type Edge } from "@xyflow/react";
import {
  useContext,
  useSyncExternalStore,
  useRef,
  useLayoutEffect,
} from "react";
import {
  type FieldItem,
  type Subgraph,
  type FieldEdge,
} from "../../../shared/src/fieldGraph";
import { EvidenceCanvas } from "./EvidenceCanvas";
import { firstChanges, type DriftAnalysis } from "../../../shared/src/drift";
import { Raw } from "../../../shared/src/Raw";
import { agentName, fieldName, origins } from "../../../shared/src/words";

export const relationText: Record<FieldEdge["kind"], string> = {
  COMPUTED_FROM: "声明输入",
  COPIED_FROM: "复制",
  SELECTED_FROM: "选中",
  WITNESSED_BY: "工具见证",
  CALL_PARAMETER: "调用参数",
};

export function relation(edge: FieldEdge) {
  if (edge.meaning === "CANDIDATE") return "候选，未确定";
  if (edge.meaning === "EXPECTED") return "预期，传递中断";
  return relationText[edge.kind];
}

export function positionText(item: FieldItem) {
  if (item.position === "FAILURE") return "签名失败结果";
  if (item.position === "WITNESS") return "工具签名回执";
  if (item.position === "PARAMETER") return "签名调用参数";
  if (item.issues.length) return "存在问题";
  return origins[item.line!.origin]?.[0] ?? "未声明来源";
}

function subscribe(refresh: () => void) {
  window.addEventListener("resize", refresh);
  return () => window.removeEventListener("resize", refresh);
}

export function FieldCanvas({
  graph,
  picked,
  select,
  analysis,
}: {
  analysis: DriftAnalysis;
  graph: Subgraph;
  picked: string;
  select: (id: string) => void;
}) {
  const raw = useContext(Raw);
  const compact = useSyncExternalStore(
    subscribe,
    () => window.innerWidth <= 580,
  );
  const column = compact ? 109 : 168;
  const viewport = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const host = viewport.current;
    if (host) host.scrollLeft = (host.scrollWidth - host.clientWidth) / 2;
  }, [graph, compact]);
  const rows: Node[][] = [];
  const nodes: Node[] = [],
    edges: Edge[] = [];
  const { levels, items } = graph;
  const first = new Set(firstChanges(analysis).map((o) => o.targetNodeId));
  const path = new Set(analysis.pathNodeIds);
  const last = Math.max(...levels.values());
  for (const item of items.values()) {
    const root = item === graph.root;
    const rank = last - levels.get(item.id)!;
    const title = raw ? item.field : fieldName(item.field);
    const name = raw ? item.agentId : agentName(item.agentId);
    const label =
      (root ? "起点 · " : "") +
      (first.has(item.id) ? "首次偏移" : positionText(item));
    const node: Node = {
      id: item.id,
      ariaRole: "button",
      ariaLabel: [title, "#" + item.event.eventNo, name, label].join(" "),
      position: { x: 0, y: rank * 108 },
      className: [
        first.has(item.id)
          ? "first-drift"
          : path.has(item.id)
            ? "drift-path"
            : "",
        item.position,
        item.line?.origin,
        item.issues.length ? "risk-node" : "",
        root ? "origin" : "",
        picked === item.id ? "current" : "",
      ].join(" "),
      data: {
        label: (
          <>
            <b>{title}</b>
            <span>
              #{item.event.eventNo} {name}
            </span>
            <span>{label}</span>
          </>
        ),
      },
    };
    nodes.push(node);
    (rows[rank] ??= []).push(node);
    for (const [i, edge] of item.inputs.entries()) {
      const source = items.get(edge.source)!;
      const id = JSON.stringify([edge.source, edge.target, edge.reference]);
      edges.push({
        id,
        source: source.id,
        target: item.id,
        type: "dependency",
        data: {
          port:
            (i - (item.inputs.length - 1) / 2) *
            Math.min(22, (column - 36) / item.inputs.length),
        },
        focusable: false,
        className: [
          path.has(edge.source) && path.has(edge.target) ? "drift-path" : "",
          edge.kind,
          edge.meaning,
          edge.transfer === "DRIFT" || edge.transfer === "MISSING"
            ? "EXPECTED"
            : "",
        ].join(" "),
        ariaLabel: relation(edge) + " " + edge.reference,
        markerEnd: { type: MarkerType.ArrowClosed },
      });
    }
  }
  const width = Math.max(...rows.map((r) => r.length)) * column;
  for (const row of rows)
    row.forEach((n, i) => (n.position.x = (i - (row.length - 1) / 2) * column));
  const positions = new Map(nodes.map((n) => [n.id, n.position.x]));
  for (const edge of edges) {
    if (levels.get(edge.source)! - levels.get(edge.target)! > 1) {
      const start = positions.get(edge.source)!;
      edge.data = { ...edge.data, lane: width / 2 + 6 - start };
    }
  }
  return (
    <div className="field-canvas" ref={viewport}>
      <div style={{ minWidth: Math.min(width, 1000) }}>
        <EvidenceCanvas
          label="字段依赖图"
          nodes={nodes}
          edges={edges}
          width={width}
          height={108 * rows.length}
          select={select}
        />
      </div>
    </div>
  );
}
