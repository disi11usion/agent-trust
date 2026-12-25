import { MarkerType, Position, type Edge, type Node } from "@xyflow/react";
import type { Agent, View } from "../../../shared/src/model";
import { drifted, YOU } from "./story";
import { actionName, agentName, headline } from "../../../shared/src/words";

export const ROW = 84;
const COLUMN = 142;

/** Place each reported result below the results it was given. */
export function layout(view: View, agents: Agent[]) {
  const depth = new Map<string, number>();
  const rows: string[][] = [];
  const nodes: Node[] = [];
  const edges: Edge[] = [];
  const add = (
    id: string,
    level: number,
    className: string,
    text: string[],
  ) => {
    const [name, value, label] = text;
    depth.set(id, level);
    (rows[level] ??= []).push(id);
    nodes.push({
      id,
      position: { x: 0, y: level * ROW },
      sourcePosition: Position.Bottom,
      targetPosition: Position.Top,
      ariaRole: "button",
      ariaLabel: label,
      className,
      data: { name, value },
    });
  };
  const link = (source: string, target: string, className: string) =>
    edges.push({
      id: source + target,
      source,
      target,
      className,
      focusable: false,
      markerEnd: { type: MarkerType.ArrowClosed },
    });
  const authorized = view.events.some((e) => e.eventType === "AUTHORIZE");
  if (authorized) add(YOU, 0, "", ["你", "", "你，确认授权"]);
  const results = view.events.filter((e) => e.content);
  for (const e of results) {
    const call = view.events.find(
      (c) => c.attemptId === e.attemptId && c.eventType === "ACCEPT",
    );
    const inputs = (call?.provided ?? e.used ?? []).filter((id) =>
      depth.has(id),
    );
    const bad = drifted(e) || !!call?.differences?.length;
    const unused = view.unused.includes(e.id);
    const value = unused ? "未引用" : headline(e);
    const kind =
      call?.actionKind ??
      agents.find((a) => a.agentId === e.agentId)?.actions[e.action]?.kind;
    add(
      e.id,
      Math.max(authorized ? 0 : -1, ...inputs.map((id) => depth.get(id)!)) + 1,
      bad
        ? "risk-node"
        : unused || e.eventType === "FAILURE"
          ? "side-node"
          : "",
      [
        agentName(e.agentId),
        value ?? "",
        [agentName(e.agentId), actionName(e.action), value]
          .filter(Boolean)
          .join(" "),
      ],
    );
    for (const id of inputs)
      link(
        id,
        e.id,
        (kind === "decide" ? "decision" : "") +
          (e.used?.includes(id) ? "" : " offered"),
      );
    if (!inputs.length && authorized) link(YOU, e.id, "grant");
  }
  const agent = new Map(results.map((e) => [e.id, e.agentId]));
  for (const row of rows) {
    // Parallel replies arrive in any order. Keep each agent in a steady place.
    row.sort((a, b) => (agent.get(a) ?? "").localeCompare(agent.get(b) ?? ""));
    row.forEach((id, i) => {
      const node = nodes.find((n) => n.id === id)!;
      node.position.x = (i - (row.length - 1) / 2) * COLUMN;
    });
  }
  return {
    nodes,
    edges,
    height: rows.length * ROW,
    width: Math.max(1, ...rows.map((r) => r.length)) * COLUMN,
  };
}
