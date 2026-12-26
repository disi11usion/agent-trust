import type { EventReport, RelationKind } from "../../../shared/src/model";

type Links = Map<string, Set<RelationKind>>;

// Only simplify the drawing. The inspector retains every signed reference.
export function traceEdges(v: EventReport, owner: Map<string, string>) {
  const incoming = new Map<string, Links>();
  for (const edge of v.backwardTrace.relations) {
    if (["INPUT_RECEIVED", "CONTEXT_OBSERVED"].includes(edge.kind)) continue;
    const source = owner.get(edge.source),
      target = owner.get(edge.target);
    if (!source || !target || source === target) continue;
    const links = incoming.get(target) ?? new Map<string, Set<RelationKind>>();
    const kinds = links.get(source) ?? new Set<RelationKind>();
    kinds.add(edge.kind);
    links.set(source, kinds);
    incoming.set(target, links);
  }
  const side = new Set(v.backwardTrace.sideBranchEventIds);
  const grants = new Set(
    v.events.filter((e) => e.eventType === "AUTHORIZE").map((e) => e.id),
  );
  const receipts = new Set(
    v.events.filter((e) => e.eventType === "EXEC_RESULT").map((e) => e.id),
  );
  const reachable = new Map<string, Set<string>>();
  return (target: string) => {
    const links = incoming.get(target) ?? new Map<string, Set<RelationKind>>();
    const sources = new Set<string>();
    const indirect = new Set<string>();
    // Side nodes can simplify their own fan-in but never replace a path to a main node.
    for (const [source, kinds] of links) {
      if (!reachable.has(source) || (side.has(source) && !side.has(target)))
        continue;
      if ([...kinds].every((k) => k === "PROVIDED" || k === "UNUSED")) continue;
      sources.add(source);
      for (const prior of reachable.get(source)!) indirect.add(prior);
    }
    reachable.set(target, new Set([...sources, ...indirect]));
    const shown = [];
    for (const [source, kinds] of links) {
      if (!reachable.has(source)) continue;
      const grant =
        kinds.has("DELEGATION_PARENT") ||
        kinds.has("CREDENTIAL_USED") ||
        kinds.has("RUN") ||
        kinds.has("AUTHORIZATION");
      const basis = kinds.has("EXECUTION_BASIS");
      if (
        !basis &&
        indirect.has(source) &&
        ((grant && grants.has(source)) ||
          (kinds.has("DATA") && receipts.has(target)))
      )
        continue;
      const style = basis
        ? "basis"
        : kinds.has("SELECTED")
          ? "chosen"
          : kinds.has("RETRY_OF")
            ? "retry"
            : kinds.has("DECISION")
              ? "decision"
              : grant || kinds.has("CONFIRMS")
                ? "grant"
                : "";
      shown.push({
        source,
        className:
          style + (sources.has(source) && !side.has(target) ? "" : " offered"),
      });
    }
    return shown;
  };
}
