import {
  ReactFlow,
  Controls,
  Background,
  Position,
  MarkerType,
  type Edge,
  type Node,
} from "@xyflow/react";
import { useState, useEffect } from "react";
import { type View, type Agent, typeName } from "./model";

export function layout(v: View, agents: Agent[]) {
  const depths = new Map<string, number>(),
    counts = new Map<number, number>();
  const nodes: Node[] = [],
    edges: Edge[] = [];
  for (const e of v.events.filter((e) => e.content)) {
    const call = v.events.find(
      (c) => c.attemptId === e.attemptId && c.eventType === "ACCEPT",
    );
    const refs = call?.provided ?? e.used ?? [];
    const level = Math.max(-1, ...refs.map((k) => depths.get(k) ?? -1)) + 1;
    depths.set(e.id, level);
    const row = counts.get(level) ?? 0;
    counts.set(level, row + 1);
    const kind = agents.find((a) => a.agentId === e.agentId)?.actions[e.action]
      ?.kind;
    const bad =
      e.eventType === "FAILURE" ||
      e.lineage?.some((f) => f.state === "PARAMETER_DRIFT") ||
      call?.differences?.length;
    nodes.push({
      id: e.id,
      position: { x: level * 210, y: row * 104 },
      type: "default",
      sourcePosition: Position.Right,
      targetPosition: Position.Left,
      className: bad ? "risk-node" : v.unused.includes(e.id) ? "side-node" : "",
      ariaLabel: e.agentId + " " + e.action,
      data: {
        label: (
          <>
            <b>{e.agentId}</b>
            <br />
            {typeName[kind ?? ""] ?? kind} · {e.action}
            <br />
            {bad
              ? "异常"
              : v.unused.includes(e.id)
                ? "未引用"
                : e.state || "#" + e.eventNo}
          </>
        ),
      },
    });
    for (const ref of refs) {
      const used = e.used?.includes(ref);
      edges.push({
        id: ref + e.id,
        source: ref,
        target: e.id,
        style: {
          stroke:
            kind === "decide" ? "var(--edge-decision)" : "var(--edge-data)",
          strokeDasharray: used ? undefined : "4 4",
        },
        markerEnd: { type: MarkerType.ArrowClosed },
      });
    }
  }
  for (const n of nodes)
    n.position.y -= ((counts.get(depths.get(n.id)!) ?? 1) - 1) * 52;
  return { nodes, edges };
}
export function Graph({ v, agents }: { v: View; agents: Agent[] }) {
  const { nodes, edges } = layout(v, agents);
  const [compact, narrow] = useState(() => window.innerWidth < 761);
  useEffect(() => {
    const media = matchMedia("(max-width:760px)");
    const change = () => narrow(media.matches);
    media.addEventListener("change", change);
    return () => media.removeEventListener("change", change);
  }, []);
  if (compact)
    for (const n of nodes) {
      n.position = { x: n.position.y * 1.78, y: n.position.x * 0.59 };
      n.targetPosition = Position.Top;
      n.sourcePosition = Position.Bottom;
    }
  const [selected, set] = useState("");
  const row =
    v.events.find((e) => e.id === selected) ??
    v.events.find((e) => e.eventType === "EXEC_REQ") ??
    v.events.find((e) => e.content);
  if (!row) return null;
  return (
    <section>
      <h2>调用图与字段来源</h2>
      <small>
        每个节点表示一次上报。实线表示已使用，虚线表示仅提供。选择节点查看原始字段和来源。
      </small>
      <div className="diagram">
        <ReactFlow
          key={String(compact) + nodes.length}
          nodes={nodes}
          edges={edges}
          nodesDraggable={false}
          nodesConnectable={false}
          onNodeClick={(_, n) => set(n.id)}
          fitView
          fitViewOptions={{ padding: 0.1, maxZoom: 1 }}
          minZoom={0.14}
          aria-label="已上报结果"
        >
          <Background />
          <Controls showInteractive={false} />
        </ReactFlow>
      </div>
      <label>
        查看结果
        <select value={row.id} onChange={(e) => set(e.target.value)}>
          {v.events
            .filter((e) => e.content)
            .map((e) => (
              <option key={e.id} value={e.id}>
                #{e.eventNo} · {e.agentId} / {e.action}
                {v.unused.includes(e.id) ? " · 未引用" : ""}
              </option>
            ))}
        </select>
      </label>
      {row.content?.error && <p className="bad">{row.content.error}</p>}
      {row.lineage?.map((f) => (
        <div key={f.field} className="source-line">
          <b>{f.field}</b>
          <span>{f.actual ?? "已隐藏"}</span>
          <span className={f.state === "PARAMETER_DRIFT" ? "bad" : ""}>
            {f.state}
          </span>
          <small>
            {Object.entries(f.sources)
              .map(([k, x]) => {
                const [id, field] = k.split(".");
                const event = v.events.find((e) => e.id === id);
                return (
                  (event ? "#" + event.eventNo : id) +
                  "." +
                  field +
                  " = " +
                  (x ?? "缺失")
                );
              })
              .join("，")}
          </small>
        </div>
      ))}
    </section>
  );
}
