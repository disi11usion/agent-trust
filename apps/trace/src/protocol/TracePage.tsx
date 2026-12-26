import { GraphTools } from "./GraphTools";
import { indexFields } from "../../../shared/src/fieldGraph";
import { FieldPath } from "./FieldPath";
import { unusedPeers } from "./steps";
import { flushSync } from "react-dom";
import { Button } from "@heroui/react";
import { useTrace } from "./useTrace";
import { useEffect, useState } from "react";
import { FieldExplorer } from "./FieldExplorer";
import { useSearchParams } from "react-router";
import { HistoryDrawer } from "../app/HistoryDrawer";
import { Inspector } from "./Inspector";
import { type EventReport } from "../../../shared/src/model";
import { BranchTools } from "./BranchTools";
import { TraceHeading } from "./TraceHeading";
import { focusParams } from "./ExecutionPoints";
import { TraceCanvas } from "./TraceCanvas";
import { DriftPanel } from "./DriftPanel";
import { TraceAuthority } from "./TraceAuthority";
import { TraceDetail } from "./TraceDetail";
export function TracePage({
  taskId,
  eventId,
}: {
  taskId?: string;
  eventId: string;
}) {
  const [params] = useSearchParams();
  const { view, switching, fieldView, error, reload } = useTrace(
    eventId,
    taskId,
    params.get("fieldEvent"),
    params.get("field"),
  );
  const inspect = params.get("inspect");
  return (
    <div
      className={fieldView ? "desk60 trace-field" : "desk60 trace-workspace"}
    >
      <HistoryDrawer view={view} />
      <div className="reading">
        {switching && (
          <span className="trace-pending" role="status">
            正在核验新起点，当前仍显示原路径
          </span>
        )}
        {error ? (
          <>
            <p role="alert" className="notice" data-tone="bad">
              {error.message}
            </p>
            <Button onPress={reload}>重新核验</Button>
          </>
        ) : view ? (
          fieldView ? (
            <FieldExplorer
              view={view}
              key={
                view.integrity.historyHash +
                params.get("fieldEvent") +
                params.get("field")
              }
              reload={reload}
            />
          ) : (
            <Trace v={view} reload={reload} initial={inspect} />
          )
        ) : (
          <p role="status">正在复验任务证据…</p>
        )}
      </div>
    </div>
  );
}

function Trace({
  v,
  reload,
  initial,
}: {
  v: EventReport;
  reload: () => void;
  initial: string | null;
}) {
  const [params, setParams] = useSearchParams();
  const field = params.get("path") ?? "";
  const [wide, expand] = useState(false);
  const [panel, panelMode] = useState<"auto" | "open" | "closed">(
    initial || field ? "open" : "auto",
  );
  useEffect(() => {
    function escape(e: KeyboardEvent) {
      if (e.key === "Escape" && !document.querySelector("dialog[open]"))
        expand(false);
    }
    window.addEventListener("keydown", escape);
    return () => window.removeEventListener("keydown", escape);
  }, []);
  const detailed = params.get("detail") === "1";
  const path = field ? indexFields(v)?.(v.currentEventId, field) : undefined;
  const highlight = new Set(
    [...(path?.items.values() ?? [])].map((n) => n.eventId),
  );
  const t = v.backwardTrace;
  const focus = v.events.find((e) => e.id === t.focusEventId)!;
  const [selection, select] = useState({ focus: focus.id, id: initial });
  if (selection.focus !== focus.id) select({ focus: focus.id, id: initial });
  const selected = v.events.find((e) => e.id === selection.id) ?? focus;
  const picked = selected.id;
  const peers = unusedPeers(
    v,
    v.events.filter((e) => e === focus || t.ancestorEventIds.includes(e.id)),
  );
  const [side, showSide] = useState(
    () =>
      params.has("side") ||
      (t.sideBranchEventIds.includes(picked) && !peers.includes(selected)),
  );
  const [extra, showExtra] = useState(() =>
    t.supportingEventIds.includes(picked),
  );
  const visible = v.events.filter(
    (e) =>
      e === focus ||
      peers.includes(e) ||
      t.ancestorEventIds.includes(e.id) ||
      (side && t.sideBranchEventIds.includes(e.id)) ||
      (extra && t.supportingEventIds.includes(e.id)),
  );
  useEffect(() => {
    window.scrollTo(0, 0);
    document
      .querySelector<HTMLElement>(".reading h1")
      ?.focus({ preventScroll: true });
  }, []);
  function pick(id: string) {
    select({ focus: focus.id, id });
    if (!params.has("inspect")) return;
    const next = new URLSearchParams(params);
    if (id === focus.id) next.delete("inspect");
    else next.set("inspect", id);
    setParams(next, { replace: true, preventScrollReset: true });
  }
  function locate(id: string) {
    // Commit the detail before focusing it so a later key press keeps its target.
    flushSync(() => {
      expand(false);
      panelMode("open");
      pick(id);
    });
    document
      .querySelector<HTMLElement>("#trace-detail h2")
      ?.focus({ preventScroll: true });
    document.getElementById("trace-detail")?.scrollIntoView({ block: "start" });
  }
  const toggle = () => expand(!wide);
  return (
    <div className={"trace-room" + (wide ? " immersive" : "")}>
      <TraceHeading v={v} focus={focus} reload={reload} />
      <div className="findings">
        <DriftPanel view={v} inspect={locate} />
        <BranchTools {...{ v, visible, extra, locate }} />
      </div>
      <div className="workspace-grid">
        <section className="path-panel" aria-label="执行路径">
          <GraphTools
            {...{
              v,
              focus,
              side,
              extra,
              showSide,
              showExtra,
              wide,
              toggle,
              pick,
            }}
            showDetails={() => {
              select({ focus: focus.id, id: focus.id });
              expand(false);
              panelMode("open");
            }}
          />
          <TraceCanvas
            v={v}
            visible={visible}
            branches={side}
            picked={picked}
            select={(id) => {
              if (id === focus.id && params.get("event") === id)
                return pick(id);
              setParams(focusParams(v, params, id, side), {
                preventScrollReset: true,
              });
            }}
            detailed={detailed}
            highlight={highlight}
          />
          <div className="legend">
            <span>追溯起点</span>
            <span>已选中</span>
            <span>未引用</span>
            <span>下一步</span>
            <small>点击节点切换起点 · 拖动画布平移</small>
          </div>
        </section>
        <Inspector
          event={selected}
          field={field}
          wide={wide}
          mode={panel}
          setMode={panelMode}
        >
          {field && selected === focus && (
            <FieldPath view={v} field={field} graph={path} />
          )}
          <TraceDetail
            v={v}
            event={selected}
            visible={visible}
            pick={pick}
            authority={<TraceAuthority view={v} inspect={locate} />}
          />
        </Inspector>
      </div>
    </div>
  );
}
