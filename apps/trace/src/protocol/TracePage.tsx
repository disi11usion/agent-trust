import { actionName } from "../../../shared/src/words";
import { PathTools, findPath, Money } from "./PathTools";
import { unusedPeers } from "./steps";
import { flushSync } from "react-dom";
import { Button } from "@heroui/react";
import { useTrace } from "./useTrace";
import { useEffect, useState } from "react";
import { FieldExplorer } from "./FieldExplorer";
import { Link, useSearchParams } from "react-router";
import { History } from "../app/History";
import { type EventReport } from "../../../shared/src/model";
import { BranchTools } from "./BranchTools";
import { TraceHeading } from "./TraceHeading";
import { points, traceUrl } from "./ExecutionPoints";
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
  const query = useTrace(
    eventId,
    taskId,
    params.get("fieldEvent"),
    params.get("field"),
  );
  const inspect = params.get("inspect");
  // Do not render an earlier owner's snapshot while rechecking a deep link.
  const view =
    query.isFetchedAfterMount && !query.isError ? query.data : undefined;
  const reload = () => void query.refetch();
  return (
    <div className="desk60">
      <History id={view?.taskId} view={view} />
      <div className="reading">
        {query.error ? (
          <>
            <p role="alert" className="notice" data-tone="bad">
              {query.error.message}
            </p>
            <Button onPress={reload}>重新核验</Button>
          </>
        ) : view ? (
          params.has("field") || params.has("fieldEvent") ? (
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
            <Trace
              key={view.integrity.historyHash}
              v={view}
              reload={reload}
              initial={inspect}
            />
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
  const detailed = params.get("detail") === "1";
  const field = params.get("path") ?? "";
  const highlight = new Set(
    [...(findPath(v, field)?.items.values() ?? [])].map((n) => n.eventId),
  );
  const t = v.backwardTrace;
  const focus = v.events.find((e) => e.id === t.focusEventId)!;
  const [picked, setPicked] = useState(
    initial && v.events.some((e) => e.id === initial) ? initial : focus.id,
  );

  const selected = v.events.find((e) => e.id === picked)!;
  const peers = unusedPeers(
    v,
    v.events.filter((e) => e === focus || t.ancestorEventIds.includes(e.id)),
  );
  const [side, showSide] = useState(
    () => t.sideBranchEventIds.includes(picked) && !peers.includes(selected),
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
  }, [focus.id]);
  // A node selects evidence within this snapshot. Only explicit trace links change the query key.
  function pick(id: string, deepLink = false) {
    setPicked(id);
    if (!deepLink && !params.has("inspect")) return;
    const next = new URLSearchParams(params);
    if (id === focus.id) next.delete("inspect");
    else next.set("inspect", id);
    setParams(next, { replace: true, preventScrollReset: true });
  }
  function locate(id: string) {
    // Commit the detail before focusing it so a later key press keeps its target.
    flushSync(() => pick(id));
    document
      .querySelector<HTMLElement>("#trace-detail h2")
      ?.focus({ preventScroll: true });
    document.getElementById("trace-detail")?.scrollIntoView({ block: "start" });
  }
  const anchor = points(v).find((e) => e.id === params.get("from"));
  return (
    <>
      <TraceHeading v={v} focus={focus} reload={reload} />
      {anchor && anchor !== focus && (
        <Link to={traceUrl(v, anchor.id)}>
          回到关键执行点 #{anchor.eventNo} {actionName(anchor.action)}
        </Link>
      )}
      <PathTools
        v={v}
        focus={focus}
        field={field}
        mode={detailed}
        change={(key, value) => {
          if (value) params.set(key, value);
          else params.delete(key);
          setParams(params, { replace: true });
        }}
      />
      <DriftPanel view={v} inspect={locate} />

      <BranchTools
        {...{ v, visible, side, extra, showSide, showExtra, locate, pick }}
      />
      <div className="trace-pair">
        <section className="panel">
          <div className="head60">
            <h2>执行路径</h2>
            <button
              className="jump"
              onClick={() => {
                pick(focus.id);
                const node =
                  document.querySelector<HTMLElement>(".backward .origin");
                node?.focus({ preventScroll: true });
                node?.scrollIntoView({ block: "center" });
              }}
            >
              定位起点 #{focus.eventNo}
            </button>
          </div>

          <TraceCanvas
            v={v}
            visible={visible}
            picked={picked}
            select={(id) => pick(id, true)}
            detailed={detailed}
            highlight={highlight}
          />
        </section>
        <div>
          {field === "amountMinor" && <Money v={v} />}
          <TraceDetail v={v} event={selected} visible={visible} pick={pick} />
        </div>
      </div>
      <TraceAuthority view={v} inspect={locate} />
    </>
  );
}
