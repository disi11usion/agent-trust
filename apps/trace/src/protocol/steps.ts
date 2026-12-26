import { focusGrant } from "../../../shared/src/authorization";
import type { EventReport, Evidence } from "../../../shared/src/model";

// Preview only direct successors. Discard transitive shortcuts, including later receipts.
export function following(v: EventReport) {
  const reach = new Map<string, Set<string>>();
  const rows = new Map(v.events.map((e) => [e.id, e]));
  const results = new Map(
    v.events
      .filter((e) => e.content && e.attemptId)
      .map((e) => [e.attemptId, e]),
  );
  const links = v.backwardTrace.relations.filter((r) => {
    if (
      [
        "ACKNOWLEDGEMENT",
        "UNUSED",
        "CONFLICT",
        "INPUT_RECEIVED",
        "CONTEXT_OBSERVED",
      ].includes(r.kind)
    )
      return false;
    // Completed attempts have signed DATA edges. Merely being offered is insufficient.
    const target = rows.get(r.target);
    if (["RECEIVED", "OBSERVED"].includes(target?.eventType ?? ""))
      return false;
    return !(r.kind === "PROVIDED" && target && results.has(target.attemptId));
  });
  for (const { source, target } of links) {
    if (!reach.has(source)) reach.set(source, new Set());
    reach.get(source)!.add(target);
  }
  const direct = reach.get(v.currentEventId) ?? new Set<string>();
  const redundant = new Set<string>();
  const stack = [...direct].flatMap((id) => [...(reach.get(id) ?? [])]);
  while (stack.length) {
    const id = stack.pop()!;
    if (redundant.has(id)) continue;
    redundant.add(id);
    stack.push(...(reach.get(id) ?? []));
  }
  const current = v.events.find((e) => e.id === v.currentEventId)!;
  const next = new Set<string>();
  for (const e of v.events) {
    if (!direct.has(e.id) || redundant.has(e.id) || e.eventType === "END")
      continue;
    const result =
      e.attemptId && e.attemptId !== current.attemptId
        ? results.get(e.attemptId)
        : undefined;
    const id =
      e.eventType === "VERDICT"
        ? e.id
        : (result?.executionBinding?.verdictEventId ?? result?.id ?? e.id);
    if (id !== current.id) next.add(id);
  }
  return [...next];
}

export function usage(v: EventReport) {
  const grant = focusGrant(v);
  const unused = new Set(grant?.unused);
  const path = new Set([v.currentEventId, ...v.backwardTrace.ancestorEventIds]);
  const omitted = new Set<string>();
  for (const { source, target, kind } of v.backwardTrace.relations) {
    if (kind === "UNUSED" && path.has(target) && !path.has(source))
      omitted.add(source);
  }
  return { grant, unused, omitted };
}

export function unusedPeers(v: EventReport, main: Evidence[]) {
  const { grant, unused, omitted } = usage(v);
  if (!grant) return [];
  const members = new Set(grant.eventIds);
  const path = new Set(main.map((e) => e.id));
  // A parallel result may never have been offered. Require the same actual upstream input
  // as a participating peer, not just a matching action, actor or value.
  const actions = new Map(v.events.map((e) => [e.id, e.action]));
  const inputs = v.backwardTrace.relations.filter(
    (r) => r.kind === "DATA" && path.has(r.source),
  );
  const shared = new Set(
    inputs
      .filter((r) => path.has(r.target))
      .map((r) => r.source + ":" + actions.get(r.target)),
  );
  const peers = new Set(
    inputs
      .filter((r) => shared.has(r.source + ":" + actions.get(r.target)))
      .map((r) => r.target),
  );
  return v.events.filter(
    (e) =>
      members.has(e.id) &&
      !path.has(e.id) &&
      (omitted.has(e.id) || (unused.has(e.id) && peers.has(e.id))),
  );
}
