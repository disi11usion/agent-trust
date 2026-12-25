import type { Evidence, EventReport } from "../../../shared/src/model";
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
export function groups(v: EventReport, visible: Evidence[], detailed: boolean) {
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
