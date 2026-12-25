import type { EventReport, Evidence } from "../../../shared/src/model";

// Preview only direct successors. Discard transitive shortcuts, including later receipts.
export function following(v: EventReport) {
  const reach = new Map<string, Set<string>>();
  const links = v.backwardTrace.relations.filter(
    (r) => !["ACKNOWLEDGEMENT", "UNUSED", "CONFLICT"].includes(r.kind),
  );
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
  const results = new Set<string>();
  for (const e of v.events) {
    if (!direct.has(e.id) || redundant.has(e.id) || e.eventType === "END")
      continue;
    const result =
      e.attemptId && e.attemptId !== current.attemptId
        ? v.events.find((x) => x.attemptId === e.attemptId && x.content)
        : undefined;
    results.add(result?.id ?? e.id);
  }
  return [...results];
}

export function unusedPeers(v: EventReport, main: Evidence[]) {
  const scope = new Set(main.map((e) => e.authorizationVersion));
  return v.events.filter(
    (e) =>
      scope.has(e.authorizationVersion) &&
      v.unused.includes(e.id) &&
      main.some((x) => x.action === e.action && x.content && x.id !== e.id),
  );
}
