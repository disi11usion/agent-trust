import { MarkerType, type Edge, type Node } from "@xyflow/react";
import { typeText } from "./Evidence";
import type { Evidence, EventReport, RelationKind } from "./model";
import { drifted } from "./story";
import { agentName, actionName, headline } from "./words";

export const role = (v: EventReport, id: string) =>
  id === v.currentEventId
    ? "追溯起点"
    : v.backwardTrace.ancestorEventIds.includes(id)
      ? "上游"
      : v.backwardTrace.supportingEventIds.includes(id)
        ? "辅助"
        : "旁支";

export const isCall = (e: Evidence) =>
  [
    "DELEGATE",
    "RETRY",
    "ACCEPT",
    "INGEST",
    "DECISION",
    "RETURN",
    "EXEC_REQ",
    "EXEC_RESULT",
    "FAILURE",
    "ACK",
    "VERDICT",
  ].includes(e.eventType);

// Collapse only protocol records belonging to one attempt. Keep every ID in the inspector.
function groups(v: EventReport, visible: Evidence[]) {
  const buckets = new Map<string, Evidence[]>();
  for (const e of visible) {
    if (role(v, e.id) === "辅助") continue;
    const key = isCall(e)
      ? "call:" + e.attemptId + (role(v, e.id) === "旁支" ? "-side" : "")
      : e.id;
    const group = buckets.get(key) ?? [];
    group.push(e);
    buckets.set(key, group);
  }
  const nodes = new Map<string, Evidence[]>();
  const owner = new Map<string, string>();
  for (const group of buckets.values()) {
    const primary =
      group.find((e) => e.id === v.currentEventId) ??
      group.find((e) => e.content) ??
      group.find((e) => e.eventType === "ACCEPT") ??
      group[0];
    nodes.set(primary.id, group);
    for (const e of group) owner.set(e.id, primary.id);
  }
  return { nodes, owner };
}

export function traceLayout(
  v: EventReport,
  visible: Evidence[],
  picked: string,
  column = 166,
) {
  const { nodes: groupsById, owner } = groups(v, visible);
  const t = v.backwardTrace;
  const incoming = new Map<string, Map<string, Set<RelationKind>>>();
  for (const edge of t.relations) {
    const source = owner.get(edge.source),
      target = owner.get(edge.target);
    if (!source || !target || source === target) continue;
    const links = incoming.get(target) ?? new Map<string, Set<RelationKind>>();
    const kinds = links.get(source) ?? new Set<RelationKind>();
    kinds.add(edge.kind);
    links.set(source, kinds);
    incoming.set(target, links);
  }
  const nodes: Node[] = [];
  const edges: Edge[] = [];
  const depths = new Map<string, number>();
  const rows: Node[][] = [];
  for (const e of visible) {
    const group = groupsById.get(e.id);
    if (!group) continue;
    const side = role(v, e.id) === "旁支";
    const links = incoming.get(e.id);
    let level = 0;
    for (const [source, kinds] of links ?? []) {
      if (!depths.has(source)) continue;
      // Keep long credential fan-out in the inspector when nearer inputs already show the path.
      if (
        (links?.size ?? 0) > 1 &&
        (kinds.has("RUN") || kinds.has("AUTHORIZATION")) &&
        v.events.find((x) => x.id === source)?.eventType === "AUTHORIZE"
      )
        continue;
      const context =
        side ||
        role(v, source) === "旁支" ||
        kinds.has("UNUSED") ||
        (kinds.has("PROVIDED") && kinds.size === 1);
      const style = kinds.has("SELECTED")
        ? "chosen"
        : kinds.has("RETRY_OF")
          ? "retry"
          : kinds.has("DECISION")
            ? "decision"
            : kinds.has("RUN") ||
                kinds.has("AUTHORIZATION") ||
                kinds.has("CONFIRMS")
              ? "grant"
              : "";
      level = Math.max(level, depths.get(source)! + 1);
      edges.push({
        id: source + e.id,
        source,
        target: e.id,
        type: "dependency",
        className: style + (context ? " offered" : ""),
        focusable: false,
        markerEnd: { type: MarkerType.ArrowClosed },
      });
    }
    const gap = group.some((x) => t.gaps.some((g) => g.eventId === x.id));
    const retry = group.some((x) => x.eventType === "RETRY");
    const decision = group.some((x) => x.eventType === "DECISION");
    const chosen = t.relations.some(
      (r) =>
        r.kind === "SELECTED" &&
        r.source === e.id &&
        owner.has(r.target) &&
        role(v, r.target) !== "旁支",
    );
    const name =
      e.content || e.eventType === "ACCEPT"
        ? agentName(e.callee ?? e.agentId)
        : typeText(e.eventType);
    const state = [
      gap && "证据缺口",
      e.eventType === "FAILURE" && "失败",
      group.some(drifted) && "偏移",
      side && "旁支",
      retry && "重试",
      chosen && "已选中",
      decision && "决策",
      e.eventType === "EXEC_RESULT" && "回执",
      e.eventType === "EXEC_REQ" && "申请",
    ]
      .filter(Boolean)
      .join(" · ");
    const value =
      e.eventType === "EXEC_RESULT" || e.eventType === "VERDICT"
        ? actionName(e.action)
        : (headline(e) ??
          (e.eventType === "AUTHORIZE"
            ? "第 " + e.authorizationVersion + " 版"
            : agentName(e.agentId)));
    const title = "#" + e.eventNo + " " + name;
    const subtitle = [state, value].filter(Boolean).join(" · ");
    const node: Node = {
      id: e.id,
      position: { x: 0, y: level * 82 },
      ariaRole: "button",
      ariaLabel: title + " " + subtitle,
      className: [
        side ? "branch" : "",
        chosen ? "chosen" : "",
        e.eventType === "FAILURE" ? "failed" : "",
        gap || group.some(drifted) ? "risk-node" : "",
        e.eventType === "EXEC_RESULT" ? "receipt" : "",
        e.id === v.currentEventId ? "origin" : "",
        owner.get(picked) === e.id ? "current" : "",
      ].join(" "),
      data: { title, subtitle },
    };
    nodes.push(node);
    depths.set(e.id, level);
    (rows[level] ??= []).push(node);
  }
  const names = new Map(visible.map((e) => [e.id, e.agentId]));
  for (const row of rows) {
    row.sort((a, b) => names.get(a.id)!.localeCompare(names.get(b.id)!));
    row.forEach((n, i) => (n.position.x = (i - (row.length - 1) / 2) * column));
  }
  for (const edge of edges) {
    const start = depths.get(edge.source)!,
      end = depths.get(edge.target)!;
    if (end - start > 1) {
      const span = Math.max(
        ...rows.slice(start + 1, end).map((row) => row.length),
      );
      edge.data = { lane: (span * column) / 2 + 12 };
    }
  }
  return {
    nodes,
    edges,
    height: rows.length * 82,
    width: Math.max(...rows.map((r) => r.length)) * column,
  };
}
