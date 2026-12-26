import type { Edge, Node } from "@xyflow/react";
import type { EventReport } from "../../../shared/src/model";

// A shortcut is a display control, never a new evidence relation.
// Only contract a single-entry, single-exit region ending in a bound receipt.
export function foldSteps(
  v: EventReport,
  nodes: Node[],
  edges: Edge[],
  expanded: Set<string>,
  open: (id: string) => void,
  spacing = 108,
) {
  const hidden = new Set<string>();
  const shortcuts: Edge[] = [];
  const byId = new Map(nodes.map((n) => [n.id, n]));
  for (const receipt of v.events) {
    const binding = receipt.executionBinding;
    if (!binding || expanded.has(receipt.id) || !byId.has(receipt.id)) continue;
    const { requestEventId: req, verdictEventId: basis } = binding;
    const block = new Set([req, basis]);
    for (const e of v.events) {
      if (
        e.eventType === "RECONFIRM" &&
        e.mandate?.confirmedRequestEventId === req &&
        edges.some((x) => x.source === e.id && x.target === basis)
      )
        block.add(e.id);
    }
    if (
      [...block].some((id) => {
        const node = byId.get(id);
        return (
          !node ||
          /origin|current|risk-node|first-drift|drift-path|highlight|branch/.test(
            node.className ?? "",
          )
        );
      })
    )
      continue;
    const incoming = edges.filter(
      (x) => !block.has(x.source) && block.has(x.target),
    );
    const outgoing = edges.filter(
      (x) => block.has(x.source) && !block.has(x.target),
    );
    if (
      incoming.length !== 1 ||
      incoming[0].target !== req ||
      outgoing.length !== 1 ||
      outgoing[0].source !== basis ||
      outgoing[0].target !== receipt.id
    )
      continue;
    const entry = byId.get(incoming[0].source);
    if (
      entry?.className?.includes("branch") ||
      incoming[0].className?.includes("grant") ||
      incoming[0].className?.includes("offered")
    )
      continue;
    if (
      receipt.afterRevocation ||
      v.events.find((e) => e.id === req)?.application?.conflictEventIds.length
    )
      continue;
    if (!edges.some((x) => x.source === req && x.target === basis)) continue;
    if (edges.some((x) => x.target === receipt.id && x.source !== basis))
      continue;
    // Removing an entire level is safe only when there are no parallel paths in it.
    if (
      [...block].some((id) =>
        nodes.some(
          (n) => n.id !== id && n.position.y === byId.get(id)!.position.y,
        ),
      )
    )
      continue;
    block.forEach((id) => hidden.add(id));
    shortcuts.push({
      ...incoming[0],
      id: "fold-" + receipt.id,
      target: receipt.id,
      className: "folded",
      data: { steps: block.size, expand: () => open(receipt.id) },
    });
  }
  const remaining = nodes.filter((n) => !hidden.has(n.id));
  const levels = [...new Set(remaining.map((n) => n.position.y))].sort(
    (a, b) => a - b,
  );
  for (const n of remaining)
    n.position.y = 16 + levels.indexOf(n.position.y) * spacing;
  return {
    nodes: remaining,
    edges: [
      ...edges.filter((e) => !hidden.has(e.source) && !hidden.has(e.target)),
      ...shortcuts,
    ],
    height: 16 + levels.length * spacing,
  };
}
