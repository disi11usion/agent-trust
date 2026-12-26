import { following } from "./steps";
import { typeText } from "./Evidence";
import { actionName, agentName } from "../../../shared/src/words";
import { MarkerType } from "@xyflow/react";
import { useSyncExternalStore } from "react";
import { EvidenceCanvas } from "./EvidenceCanvas";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { traceLayout } from "./traceLayout";

const narrow = () => window.matchMedia("(max-width: 580px)");
function resize(notify: () => void) {
  const query = narrow();
  query.addEventListener("change", notify);
  return () => query.removeEventListener("change", notify);
}

export function TraceCanvas({
  v,
  visible,
  picked,
  select,
  detailed,
  highlight,
}: {
  detailed: boolean;
  highlight: Set<string>;
  v: EventReport;
  visible: Evidence[];
  picked: string;
  select: (id: string) => void;
}) {
  const compact = useSyncExternalStore(resize, () => narrow().matches);
  const { nodes, edges, width, height } = traceLayout(
    v,
    visible,
    picked,
    compact ? 108 : 162,
    detailed,
    highlight,
  );
  const represented = new Set<string>();
  for (const n of nodes) {
    const records = n.data.group as Evidence[];
    for (const record of records) represented.add(record.id);
    n.data.label = (
      <>
        <b>{String(n.data.title)}</b>
        <span>{String(n.data.subtitle)}</span>
        {detailed &&
          records.map((x) => (
            <button
              key={x.id}
              className="record-link nodrag"
              aria-current={x.id === v.currentEventId ? "step" : undefined}
              onClick={(event) => {
                event.stopPropagation();
                select(x.id);
              }}
            >
              #{x.eventNo} {typeText(x.eventType)}
            </button>
          ))}
      </>
    );
  }
  const preview = following(v).filter((id) => !represented.has(id));
  if (
    !v.revoked &&
    v.proposals.some((p) => p.id === v.currentEventId && p.canConfirm)
  )
    preview.push("waiting");
  const step = compact ? 108 : 162;
  preview.forEach((id, i) => {
    const next = v.events.find((e) => e.id === id);
    const title = next
      ? "#" +
        next.eventNo +
        " " +
        (next.eventType === "EXEC_RESULT"
          ? actionName(next.action)
          : next.content
            ? agentName(next.agentId)
            : typeText(next.eventType))
      : "等业务端确认";
    nodes.push({
      id,
      className: id === picked ? "next current" : "next",
      position: { x: (i - (preview.length - 1) / 2) * step, y: height },
      focusable: !!next,
      ariaLabel: title,
      data: { label: <>{title}</> },
    });
    edges.push({
      id: "next" + id,
      source: v.currentEventId,
      target: id,
      type: "dependency",
      focusable: false,
      className: "next",
      markerEnd: { type: MarkerType.ArrowClosed },
    });
  });
  return (
    <EvidenceCanvas
      nodes={nodes}
      edges={edges}
      width={width}
      height={height + (preview.length ? 86 : 0)}
      select={(id) => {
        if (id !== "waiting") select(id);
      }}
      label="反向追溯图"
    />
  );
}
