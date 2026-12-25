import { PathTools, findPath, Money } from "./PathTools";
import { unusedPeers } from "./steps";
import { flushSync } from "react-dom";
import { Button } from "@heroui/react";
import { useTrace } from "./useTrace";
import { useEffect, useState } from "react";
import { FieldExplorer } from "./FieldExplorer";
import { Link, useNavigate, useSearchParams } from "react-router";
import { History } from "../app/History";
import { type EventReport } from "../../../shared/src/model";
import {
  caption,
  points,
  summary,
  traceUrl,
  CopyTraceLink,
} from "./ExecutionPoints";
import { TraceCanvas } from "./TraceCanvas";
import { DriftPanel } from "./DriftPanel";
import { TraceAuthority } from "./TraceAuthority";
import { TraceDetail } from "./TraceDetail";
import { agentName, actionName, callState } from "../../../shared/src/words";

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
      <History id={view?.taskId} />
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
              key={view.integrity.historyHash + inspect}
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
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const detailed = params.get("detail") === "1";
  const field = params.get("path") ?? "";
  const highlight = new Set(
    [...(findPath(v, field)?.items.values() ?? [])].map((n) => n.eventId),
  );
  const t = v.backwardTrace;
  const focus = v.events.find((e) => e.id === t.focusEventId)!;
  const [picked, pick] = useState(
    initial && v.events.some((e) => e.id === initial) ? initial : focus.id,
  );
  const [side, showSide] = useState(false);
  const [extra, showExtra] = useState(false);

  const selected = v.events.find((e) => e.id === picked)!;
  const choices = points(v);
  if (!choices.includes(focus)) choices.unshift(focus);
  const peers = unusedPeers(
    v,
    v.events.filter((e) => e === focus || t.ancestorEventIds.includes(e.id)),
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
  function locate(id: string) {
    // Commit the detail before focusing it so a later key press keeps its target.
    flushSync(() => pick(id));
    document
      .querySelector<HTMLElement>("#trace-detail h2")
      ?.focus({ preventScroll: true });
    document.getElementById("trace-detail")?.scrollIntoView({ block: "start" });
  }
  const anchor =
    points(v).find((e) => e.id === params.get("from")) ??
    points(v).find((e) => e === focus) ??
    points(v).at(-1);
  function select(id: string) {
    if (id === focus.id) return locate(id);
    const dest = new URLSearchParams({ event: id });
    if (anchor && anchor.id !== id) dest.set("from", anchor.id);
    if (detailed) dest.set("detail", "1");
    navigate("/" + v.taskId + "?" + dest);
  }
  return (
    <>
      <div className="head60">
        <h1 tabIndex={-1}>{actionName(focus.action)}是怎么来的</h1>
        <div className="button-row">
          <Link to={"/" + v.taskId}>返回完整任务</Link>
          <CopyTraceLink />
          <Button variant="outline" onPress={reload}>
            重新核验
          </Button>
        </div>
      </div>
      <div className="trace-header">
        <label>
          追溯起点
          <select
            value={focus.id}
            onChange={(e) => navigate(traceUrl(v, e.target.value))}
          >
            {choices.map((e) => (
              <option key={e.id} value={e.id}>
                {caption(e)}
              </option>
            ))}
          </select>
        </label>
        <div>
          <strong>{summary(v, focus)}</strong>
          <p>
            {focus.action} · {focus.eventType}
          </p>
          <small>
            任务 #{v.taskId.slice(0, 8)} · 已复验 {v.events.length} 条证据
          </small>
        </div>
      </div>
      <p>
        {agentName(focus.agentId)} · {caption(focus)}。
        {v.authorizationContext.authorizationVersion && (
          <>依据授权第 {v.authorizationContext.authorizationVersion} 版。</>
        )}
      </p>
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

      <div className="button-row">
        <b>上游 {t.ancestorEventIds.length} 条</b>
        <button
          className="choice"
          aria-pressed={side}
          onClick={() => {
            showSide(!side);
            pick(focus.id);
          }}
        >
          旁支证据 {t.sideBranchEventIds.length}
        </button>
        <button
          className="choice"
          aria-pressed={extra}
          onClick={() => {
            showExtra(!extra);
            pick(focus.id);
          }}
        >
          辅助证据 {t.supportingEventIds.length}
        </button>
        {t.gaps.length ? (
          t.gaps.map((g) => (
            <button
              key={g.eventId}
              className="bad"
              onClick={() => locate(g.eventId)}
            >
              缺口 #{v.events.find((e) => e.id === g.eventId)?.eventNo} ·{" "}
              {g.reason === "MISSING" ? "来源缺失" : callState(g.reason).label}
            </button>
          ))
        ) : (
          <small>主路径未发现证据缺口</small>
        )}
      </div>
      {extra && (
        <section className="panel">
          <h2>辅助核验证据</h2>
          <p className="muted">
            列出相关确认、其他查询和冲突记录。点击查询可查看是否有回执引用。
          </p>
          <div className="button-row">
            {visible
              .filter((e) => t.supportingEventIds.includes(e.id))
              .map((e) => (
                <button
                  key={e.id}
                  className="choice"
                  onClick={() => locate(e.id)}
                >
                  {caption(e)}
                </button>
              ))}
          </div>
        </section>
      )}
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
            select={select}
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
