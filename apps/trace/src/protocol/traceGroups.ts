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
    "RECEIVED",
    "OBSERVED",
    "VERDICT",
  ].includes(e.eventType);

// Fold only a unique request -> declaration -> grant chain, within one visible role.
// A shared root must not make an earlier authorization the parent of a later request.
function contexts(v: EventReport, visible: Evidence[]) {
  const owners = new Map<string, string>();
  const ids = new Set(visible.map((e) => e.id));
  const outgoing = new Map<string, Set<string>>();
  for (const { kind, source, target } of v.backwardTrace.relations) {
    if (kind !== "AUTHORIZATION" && kind !== "REQUEST_CONTEXT") continue;
    const links = outgoing.get(source) ?? new Set<string>();
    links.add(target);
    outgoing.set(source, links);
  }
  const unique = (a: string, b: string) =>
    outgoing.get(a)?.size === 1 && outgoing.get(a)?.has(b);
  for (const g of v.authorizationHistory) {
    const {
      authorizationEventId: grant,
      declarationEventId: decl,
      userRequestEventId: request,
    } = g;
    const sameBranch = (id: string) =>
      ids.has(id) &&
      id !== v.currentEventId &&
      (role(v, id) === "旁支") === (role(v, grant) === "旁支");
    if (!ids.has(grant) || !sameBranch(decl) || !unique(decl, grant)) continue;
    owners.set(decl, grant);
    if (sameBranch(request) && unique(request, decl))
      owners.set(request, grant);
  }
  return owners;
}

export function groups(v: EventReport, visible: Evidence[], detailed: boolean) {
  const bases = new Set(
    v.backwardTrace.relations
      .filter((r) => r.kind === "EXECUTION_BASIS")
      .map((r) => r.source),
  );
  const context = detailed ? new Map<string, string>() : contexts(v, visible);
  const buckets = new Map<string, Evidence[]>();
  for (const e of visible) {
    if (role(v, e.id) === "辅助") continue;
    // Keep the signed basis and the receipt in separate, addressable nodes.
    const separate =
      e.eventType === "EXEC_RESULT" ||
      (e.eventType === "VERDICT" && !bases.has(e.id));
    const key =
      isCall(e) && !separate
        ? "call:" + e.attemptId + (role(v, e.id) === "旁支" ? "-side" : "")
        : (context.get(e.id) ?? e.id);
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
