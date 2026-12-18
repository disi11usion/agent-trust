import { BaseEdge, MarkerType, type EdgeProps } from "@xyflow/react";
import type { layout } from "../../lib/graph";

type Plot = ReturnType<typeof layout>;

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
  const x = sourceX + Number(data?.outPort ?? 0);
  const end = targetX + Number(data?.inPort ?? 0);
  const mid = (sourceY + targetY) / 2;
  const r = Math.sign((Number.isFinite(outside) ? outside : end) - x) * 6;
  const path = Number.isFinite(outside)
    ? `M${x} ${sourceY} V${sourceY + 6} q0 6 ${r} 6 H${outside - r} q${r} 0 ${r} 6 V${targetY - 18} q0 6 ${-r} 6 H${end + r} q${-r} 0 ${-r} 6 V${targetY}`
    : x === end
      ? `M${x} ${sourceY} V${targetY}`
      : `M${x} ${sourceY} V${mid - 6} q0 6 ${r} 6 H${end - r} q${r} 0 ${r} 6 V${targetY}`;
  return <BaseEdge path={path} style={style} markerEnd={markerEnd} />;
}
export const edgeTypes = { routed: RoutedEdge };

const palette: Record<string, string> = {
  AUTHORIZATION: "var(--edge-grant)",
  DATA: "var(--edge-data)",
  DECISION: "var(--edge-decision)",
  INVOCATION: "var(--edge-call)",
};
const legend: Record<string, string> = {
  INVOCATION: "调用",
  AUTHORIZATION: "授权",
  DATA: "数据",
  DECISION: "决策",
  RETRY_OF: "重试",
  REPLAN_OF: "重规划",
};

export function routeEdges(plotted: Plot, compact: boolean, path?: string[]) {
  const heights = new Map(plotted.nodes.map((n) => [n.id, n.y]));
  const left = Math.min(...plotted.nodes.map((n) => n.x)) - 18;
  const right =
    Math.max(...plotted.nodes.map((n) => n.x)) + (compact ? 119 : 234);
  const positions = new Map(plotted.nodes.map((n) => [n.id, n.x]));
  const pathIds = new Set(path);
  return plotted.links.map((l) => {
    const highlight =
      (l.kind === "DATA" || l.kind === "DECISION") &&
      pathIds.has(l.source) &&
      pathIds.has(l.target);
    const color = highlight
      ? "var(--edge-data)"
      : (palette[l.kind] ?? "var(--edge-retry)");
    const direction = Math.sign(
      positions.get(l.target)! - positions.get(l.source)!,
    );
    const long =
      heights.get(l.target)! - heights.get(l.source)! > plotted.rankGap;
    const offset = (compact ? 18 : 40) * (long ? 2 : 1);
    // Long authorization links bypass the left side of the graph. Other long links use the right.
    const exit = long ? (l.kind === "AUTHORIZATION" ? -1 : 1) : direction;
    return {
      id: l.source + ":" + l.target,
      source: l.source,
      target: l.target,
      ariaLabel: l.kinds.map((k) => legend[k] ?? k).join("、"),
      type: "routed",
      data: {
        outside: long ? (l.kind === "AUTHORIZATION" ? left : right) : undefined,
        outPort: exit * offset,
        inPort: (long ? exit : -direction) * offset,
      },
      style: {
        strokeWidth: highlight ? 2.8 : 1.4,
        stroke: color,
        opacity: path && !highlight ? 0.42 : 1,
        strokeDasharray:
          l.kind === "AUTHORIZATION"
            ? "5 5"
            : l.kind === "DECISION"
              ? "3 3"
              : undefined,
      },
      markerEnd: { type: MarkerType.ArrowClosed, color, width: 12, height: 12 },
    };
  });
}
export function EdgeLegend({ plotted }: { plotted: Plot }) {
  const routeKinds = new Set(plotted.links.map((l) => l.kind));
  return (
    <div className="edge-key" aria-label="连线图例">
      {Object.keys(legend)
        .filter((k) => routeKinds.has(k))
        .map((k) => (
          <span key={k}>
            <i
              style={{
                borderColor: palette[k] ?? "var(--edge-retry)",
                borderStyle:
                  k === "AUTHORIZATION"
                    ? "dashed"
                    : k === "DECISION"
                      ? "dotted"
                      : "solid",
              }}
            />
            {legend[k]}
          </span>
        ))}
    </div>
  );
}
