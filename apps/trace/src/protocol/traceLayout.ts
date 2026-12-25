import { MarkerType, type Edge, type Node } from "@xyflow/react";
import { typeText } from "./Evidence";
import { traceEdges } from "./traceEdges";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { firstChanges } from "../../../shared/src/drift";
import { drifted } from "./story";
import { agentName, actionName, headline } from "../../../shared/src/words";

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
function groups(v: EventReport, visible: Evidence[], detailed: boolean) {
  const bases = new Set(
    v.backwardTrace.relations
      .filter((r) => r.kind === "EXECUTION_BASIS")
      .map((r) => r.source),
  );
  const buckets = new Map<string, Evidence[]>();
  for (const e of visible) {
    if (role(v, e.id) === "辅助") continue;
    // Keep the signed basis and the receipt in separate, addressable nodes.
    const separate =
      !detailed &&
      (e.eventType === "EXEC_RESULT" ||
        (e.eventType === "VERDICT" && !bases.has(e.id)));
    const key =
      !detailed &&
      ["ROOT", "REQUEST", "DECLARE", "AUTHORIZE"].includes(e.eventType)
        ? "context"
        : isCall(e) && !separate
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
      group.find((e) => e.eventType === "EXEC_RESULT") ??
      group.find((e) => e.eventType === "AUTHORIZE") ??
      group.find((e) => bases.has(e.id)) ??
      group.find((e) => e.content) ??
      group.find((e) => e.eventType === "ACCEPT") ??
      group[0];
    nodes.set(primary.id, group);
    for (const e of group) owner.set(e.id, primary.id);
  }
  return { nodes, owner, bases };
}

export function traceLayout(
  v: EventReport,
  visible: Evidence[],
  picked: string,
  column = 166,
  detailed = false,
  highlight = new Set<string>(),
) {
  const { nodes: groupsById, owner, bases } = groups(v, visible, detailed);
  const t = v.backwardTrace;
  const incoming = traceEdges(v, owner);
  const first = new Set(
    firstChanges(v.driftAnalysis).map((o) => owner.get(o.eventId)),
  );
  const pathNodes = new Set(v.driftAnalysis.pathNodeIds);
  const path = new Set(
    v.fieldGraph.nodes
      .filter((n) => pathNodes.has(n.id))
      .map((n) => owner.get(n.eventId)),
  );
  const nodes: Node[] = [];
  const edges: Edge[] = [];
  const depths = new Map<string, number>();
  const rows: Node[][] = [];
  for (const e of visible) {
    const group = groupsById.get(e.id);
    if (!group) continue;
    const side = role(v, e.id) === "旁支";
    let level = 0;
    for (const { source, className } of incoming(e.id)) {
      level = Math.max(level, depths.get(source)! + 1);
      edges.push({
        id: source + e.id,
        source,
        target: e.id,
        type: "dependency",
        className,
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
        : bases.has(e.id)
          ? "执行依据"
          : typeText(e.eventType);
    const unused = v.unused.includes(e.id);
    const participates = t.relations.some(
      (r) => r.source === e.id && r.kind === "DATA" && owner.has(r.target),
    );
    const state = [
      bases.has(e.id) && "可信",
      gap && "证据缺口",
      e.eventType === "FAILURE" && "失败",
      first.has(e.id) ? "首次偏移" : group.some(drifted) && "偏移",
      unused ? "未引用" : side ? "旁支" : !chosen && participates ? "参与" : "",
      retry && "重试",
      chosen && "已选中",
      decision && !chosen && "决策",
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
    const title =
      "#" +
      e.eventNo +
      " " +
      (group.some((x) => x.eventType === "AUTHORIZE")
        ? "用户需求与授权"
        : name);
    const subtitle = [state, value].filter(Boolean).join(" · ");
    const node: Node = {
      id: e.id,
      position: { x: 0, y: level * 82 },
      ariaRole: "button",
      ariaLabel: title + " " + subtitle,
      className: [
        first.has(e.id) ? "first-drift" : path.has(e.id) ? "drift-path" : "",
        bases.has(e.id) ? "basis" : "",
        side ? "branch" : "",
        unused ? "unused" : "",
        group.some((x) => highlight.has(x.id)) ? "highlight" : "",
        chosen ? "chosen" : "",
        e.eventType === "FAILURE" ? "failed" : "",
        gap || group.some(drifted) ? "risk-node" : "",
        e.eventType === "EXEC_RESULT" ? "receipt" : "",
        e.id === v.currentEventId ? "origin" : "",
        owner.get(picked) === e.id ? "current" : "",
      ].join(" "),
      data: {
        title,
        subtitle,
        group:
          detailed && isCall(e)
            ? v.events.filter((x) => x.attemptId === e.attemptId)
            : group,
      },
    };
    nodes.push(node);
    depths.set(e.id, level);
    (rows[level] ??= []).push(node);
  }
  const names = new Map(visible.map((e) => [e.id, e.agentId]));
  let height = 16;
  for (const row of rows) {
    let tallest = 0;
    for (const node of row) {
      const size = detailed
        ? 60 + 32 * (node.data.group as Evidence[]).length
        : 66;
      node.position.y = height;
      node.style = { height: size };
      tallest = Math.max(tallest, size);
    }
    height += tallest + 36;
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
    height,
    width: Math.max(...rows.map((r) => r.length)) * column,
  };
}
