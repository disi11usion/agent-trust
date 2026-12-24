import type { Evidence, Lineage, View } from "./model";

export type FieldNode = {
  id: string;
  eventId: string;
  position: "OUTPUT" | "WITNESS" | "PARAMETER" | "FAILURE";
  field: string;
  agentId: string;
  sensitive: boolean;
  value: string | null;
};
export type FieldEdge = {
  source: string;
  target: string;
  kind:
    | "COPIED_FROM"
    | "SELECTED_FROM"
    | "COMPUTED_FROM"
    | "WITNESSED_BY"
    | "CALL_PARAMETER";
  meaning: "MATCHED" | "DECLARED" | "EXPECTED" | "CANDIDATE";
  reference: string;
  transfer: Lineage["transfer"];
};
export const issueText = {
  MISSING_RESULT: "未引用匹配的上游结果",
  MISSING_FIELD: "上游结果缺少字段",
  MISSING_PARAMETER: "调用参数缺失",
  MISSING_SELF: "本次结果缺少字段",
  AMBIGUOUS_COPY: "复制来源不唯一",
  MISSING_TRANSFER: "转交字段缺失",
  TRANSFER_DRIFT: "转交发生偏移",
  RESULT_DRIFT: "结果与预期不同",
};
export type FieldIssue = {
  target: string;
  reference: string;
  reason: keyof typeof issueText;
  sourceEventId: string | null;
};
export type FieldGraph = {
  nodes: FieldNode[];
  edges: FieldEdge[];
  issues: FieldIssue[];
};
export type FieldItem = FieldNode & {
  event: Evidence;
  line?: Lineage;
  inputs: FieldEdge[];
  issues: FieldIssue[];
};
export type Subgraph = {
  root: FieldItem;
  wide: boolean;
  items: Map<string, FieldItem>;
  levels: Map<string, number>;
  issues: FieldIssue[];
};

export function fieldUrl(
  view: View,
  focus: string,
  owner: string,
  field: string,
) {
  return (
    "/workbench/" +
    view.taskId +
    "?" +
    new URLSearchParams({ event: focus, fieldEvent: owner, field })
  );
}

// Only join server references and slice the verified graph. Never guess sources from values.
export function indexFields(view: View) {
  const events = new Map(view.events.map((e) => [e.id, e]));
  const all = new Map<string, FieldItem>();
  const outputs = new Map<string, FieldItem>();
  for (const node of view.fieldGraph.nodes) {
    const event = events.get(node.eventId);
    if (!event || all.has(node.id)) return;
    const line =
      node.position === "OUTPUT"
        ? event.lineage?.find((l) => l.field === node.field)
        : undefined;
    if (node.position === "OUTPUT" && !line) return;
    const sensitive = node.sensitive || !!line?.sensitive;
    const item: FieldItem = {
      ...node,
      event,
      line,
      sensitive,
      value: sensitive ? null : line ? line.actual : node.value,
      inputs: [],
      issues: [],
    };
    all.set(node.id, item);
    if (line) outputs.set(node.eventId + "." + line.field, item);
  }
  for (const edge of view.fieldGraph.edges) {
    const to = all.get(edge.target),
      from = all.get(edge.source);
    if (
      !to ||
      !from ||
      to.event.authorizationVersion !== from.event.authorizationVersion
    )
      return;
    to.inputs.push(edge);
  }
  for (const issue of view.fieldGraph.issues) {
    const target = all.get(issue.target);
    if (!target) return;
    target.issues.push(issue);
  }
  return (event: string, field: string): Subgraph | undefined => {
    const root = outputs.get(event + "." + field);
    if (!root) return;
    const items = new Map<string, FieldItem>();
    const pending = new Map<string, number>();
    const queue = [root];
    for (let i = 0; i < queue.length; i++) {
      const item = queue[i];
      if (items.has(item.id)) continue;
      items.set(item.id, item);
      for (const edge of item.inputs) {
        pending.set(edge.source, (pending.get(edge.source) ?? 0) + 1);
        queue.push(all.get(edge.source)!);
      }
    }
    // Process a shared predecessor only after all its downstream uses have contributed.
    const levels = new Map([[root.id, 0]]);
    const order = [root];
    for (let i = 0; i < order.length; i++) {
      const item = order[i];
      for (const { source } of item.inputs) {
        levels.set(
          source,
          Math.max(levels.get(source) ?? 0, levels.get(item.id)! + 1),
        );
        const count = pending.get(source)! - 1;
        pending.set(source, count);
        if (!count) order.push(items.get(source)!);
      }
    }
    if (order.length !== items.size || pending.has(root.id)) return;
    const widths = new Map<number, number>();
    for (const level of levels.values())
      widths.set(level, (widths.get(level) ?? 0) + 1);
    return {
      root,
      wide: Math.max(...widths.values()) > 3,
      items: new Map(order.map((n) => [n.id, n])),
      levels,
      issues: order.flatMap((n) => n.issues),
    };
  };
}
