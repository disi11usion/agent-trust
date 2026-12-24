import type { Evidence, Lineage, View } from "./model";

export type Hop = {
  event: Evidence;
  lineage: Lineage;
  // Whether an earlier hop in the list supplied this value.
  follows: boolean;
  // Sources outside the evidence chain: call parameters, own fields and signed receipts.
  outside: [string, string, string | null][];
};

function hop(view: View, event: Evidence, field: string) {
  const lineage = event.lineage?.find((l) => l.field === field);
  if (!lineage) return;
  const sources = Object.entries(lineage.sources).map(([ref, value]) => {
    const dot = ref.indexOf(".");
    const source = view.events.find((e) => e.id === ref.slice(0, dot));
    return { id: ref.slice(0, dot), field: ref.slice(dot + 1), value, source };
  });
  const inside = sources.flatMap(({ source, field }) =>
    source ? [{ event: source, field }] : [],
  );
  const outside = sources
    .filter((s) => !s.source)
    .map((s): Hop["outside"][number] => [s.id, s.field, s.value]);
  return { row: { event, lineage, follows: !!inside.length, outside }, inside };
}

/** Follow one field from a result back to where it entered the call chain. */
export function trace(view: View, start: Evidence, field: string): Hop[] {
  const hops: Hop[] = [];
  let next = [{ event: start, field }];
  // Several inputs merge here. Show each of them and stop, there is no single path.
  while (next.length) {
    const found = next.flatMap((n) => hop(view, n.event, n.field) ?? []);
    hops.unshift(...found.map((f) => f.row));
    const inside = found.length === 1 ? found[0].inside : [];
    next = inside.filter((n) => !hops.some((h) => h.event === n.event));
  }
  return hops;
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
