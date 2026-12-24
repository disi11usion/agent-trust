import { indexFields } from "../../../shared/src/fieldGraph";
import type { Evidence, Lineage, View } from "../../../shared/src/model";

export type Hop = {
  event: Evidence;
  lineage: Lineage;
  // Whether an earlier hop in the list supplied this value.
  follows: boolean;
  // Sources outside the evidence chain: call parameters, own fields and signed receipts.
  outside: [string, string, string | null][];
};

/** Compact case reading order from the same field graph as the workbench. */
export function trace(view: View, start: Evidence, field: string): Hop[] {
  const graph = indexFields(view)?.(start.id, field);
  if (!graph) return [];
  return [...graph.items.values()].reverse().flatMap((item) => {
    if (!item.line) return [];
    const outside: Hop["outside"] = [];
    let follows = false;
    for (const edge of item.inputs) {
      const from = graph.items.get(edge.source)!;
      if (from.line) follows = true;
      else
        outside.push([
          from.position === "PARAMETER"
            ? "input"
            : from.position === "FAILURE"
              ? from.event.id
              : from.agentId,
          from.field,
          from.value,
        ]);
    }
    return [{ event: item.event, lineage: item.line, follows, outside }];
  });
}

/** Facts listed for the reader. None of them changes the trace conclusion. */
export type Notice = {
  event: Evidence;
  kind: "drift" | "failure" | "unused" | "external";
};
export function notices(view: View) {
  return view.events.flatMap((event): Notice[] => {
    if (event.differences?.length) return [{ event, kind: "drift" }];
    if (event.eventType === "FAILURE") return [{ event, kind: "failure" }];
    if (view.unused.includes(event.id)) return [{ event, kind: "unused" }];
    if (event.sourceType === "EXTERNAL_UNTRUSTED" && event.content)
      return [{ event, kind: "external" }];
    return [];
  });
}
