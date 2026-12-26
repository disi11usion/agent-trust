import { following } from "./steps";
import { typeText } from "./Evidence";
import { actionName, agentName, valueText } from "../../../shared/src/words";
import { MarkerType } from "@xyflow/react";
import { useState, useSyncExternalStore, useRef, useLayoutEffect } from "react";
import { EvidenceCanvas } from "./EvidenceCanvas";
import { EventIcon } from "./EventIcon";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { traceLayout } from "./traceLayout";
import { foldSteps } from "./foldSteps";

const narrow = () => matchMedia("(max-width:640px)");
function resize(notify: () => void) {
  const q = narrow();
  q.addEventListener("change", notify);
  return () => q.removeEventListener("change", notify);
}

export function TraceCanvas({
  v,
  visible,
  picked,
  select,
  detailed,
  highlight,
  branches,
}: {
  v: EventReport;
  visible: Evidence[];
  picked: string;
  select: (id: string) => void;
  detailed: boolean;
  highlight: Set<string>;
  branches: boolean;
}) {
  const compact = useSyncExternalStore(resize, () => narrow().matches);
  const [expanded, setExpanded] = useState(new Set<string>());
  const [controls, setControls] = useState<HTMLDivElement | null>(null);
  const scroller = useRef<HTMLDivElement>(null);
  const step = compact ? 116 : 230;
  const layout = traceLayout(v, visible, picked, step, detailed, highlight);
  const { width } = layout;
  const { nodes, edges, height } =
    detailed || branches
      ? layout
      : foldSteps(
          v,
          layout.nodes,
          layout.edges,
          expanded,
          (id) => setExpanded((old) => new Set([...old, id])),
          compact ? 98 : 108,
        );
  const owners = new Map<string, string>();
  for (const n of nodes) {
    const records = n.data.group as Evidence[];
    for (const record of records) owners.set(record.id, n.id);
  }
  const previews = following(v);
  const missing: string[] = [];
  for (const id of previews) {
    const owner = owners.get(id);
    if (!owner) {
      missing.push(id);
      continue;
    }
    const edge = edges.find(
      (e) => e.source === v.currentEventId && e.target === owner,
    );
    if (edge) {
      edge.className += " next";
      const node = nodes.find((n) => n.id === owner)!;
      node.className += " next";
    }
  }
  if (
    !v.revoked &&
    !v.expired &&
    v.proposals.some((p) => p.id === v.currentEventId && p.canConfirm)
  )
    missing.push("waiting");
  missing.forEach((id, i) => {
    const e = v.events.find((x) => x.id === id);
    const title = e
      ? "#" +
        e.eventNo +
        " " +
        (e.eventType === "EXEC_RESULT"
          ? actionName(e.action)
          : e.content
            ? agentName(e.agentId)
            : typeText(e.eventType))
      : "等业务端确认";
    nodes.push({
      id,
      className: "next" + (id === picked ? " current" : ""),
      position: { x: (i - (missing.length - 1) / 2) * step, y: height },
      focusable: !!e,
      ariaRole: e ? "button" : undefined,
      ariaLabel: title,
      data: { title, subtitle: e ? "下一步" : "等待确认", group: [], event: e },
      style: { height: 66 },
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
  const rows = new Map<number, number>();
  for (const n of nodes)
    rows.set(n.position.y, (rows.get(n.position.y) ?? 0) + 1);
  for (const n of nodes) {
    const records = n.data.group as Evidence[],
      e = n.data.event as Evidence | undefined;
    const parallel = rows.get(n.position.y)! > 1;
    const size = compact ? (parallel ? 106 : 186) : parallel ? 190 : 228;
    n.position.x -= size / 2;
    n.style = { ...n.style, width: size };
    const receipt = e?.eventType === "EXEC_RESULT";
    const amount = e?.lineage?.find(
      (l) => l.field === "amountMinor" && !l.sensitive,
    )?.actual;
    const title = receipt
      ? agentName(e.agentId) + actionName(e.action)
      : String(n.data.title).replace(/^#\d+ /, "");
    const subtitle =
      n.className?.includes("next") && amount
        ? "下一步 · " + valueText("amountMinor", amount)
        : receipt && amount
          ? String(n.data.subtitle).replace(
              / · [^·]+$/,
              " · " + valueText("amountMinor", amount),
            )
          : String(n.data.subtitle);
    n.data.label = (
      <>
        <div className="node-line">
          {e && !(compact && parallel) && (
            <EventIcon
              event={e}
              kind={records.find((x) => x.actionKind)?.actionKind}
            />
          )}
          <div className="node-text" title={title + " · " + subtitle}>
            <b>{title}</b>
            <span>{subtitle}</span>
          </div>
          {e && <small>#{e.eventNo}</small>}
        </div>
        {detailed &&
          records.map((x) => (
            <button
              key={x.id}
              className="record-link nodrag"
              aria-current={x.id === v.currentEventId ? "step" : undefined}
              onClick={(ev) => {
                ev.stopPropagation();
                select(x.id);
              }}
            >
              #{x.eventNo} {typeText(x.eventType)}
            </button>
          ))}
      </>
    );
  }
  const extent = height + (missing.length ? 102 : 0);
  const focusY = nodes.find((n) => n.id === v.currentEventId)?.position.y ?? 0;
  useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const y = (focusY / extent) * el.scrollHeight;
    if (y < el.scrollTop || y + 175 > el.scrollTop + el.clientHeight)
      el.scrollTop = y - el.clientHeight / 2;
  }, [focusY, extent, v.currentEventId]);
  return (
    <div className="graph-stage">
      <div className="graph-scroll" ref={scroller}>
        <EvidenceCanvas
          controls={controls}
          nodes={nodes}
          edges={edges}
          width={Math.max(width, missing.length * step)}
          height={extent}
          select={(id) => {
            if (id !== "waiting") select(id);
          }}
          persistent
          label="反向追溯图"
        />
      </div>
      <div ref={setControls} className="zoom-dock" />
      {!detailed && !branches && expanded.size > 0 && (
        <button
          className="collapse-steps"
          onClick={() => setExpanded(new Set())}
        >
          收起步骤
        </button>
      )}
    </div>
  );
}
