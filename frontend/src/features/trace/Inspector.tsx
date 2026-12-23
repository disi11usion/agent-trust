import { ForwardSources, type Jump } from "./ForwardSources";
import { ShieldCheck } from "lucide-react";
import { TaskAudit } from "./TaskAudit";
import { RiskSignals } from "./RiskSignals";
import type { Run } from "../../lib/run";
import { Verdict } from "./Verdict";
import { ParameterPaths } from "./ParameterPaths";
import { EventDetail } from "./EventDetail";
import {
  isTraceTarget,
  type Graph,
  type Review,
  type Event,
} from "../../lib/model";

export function Inspector({
  taskId,
  run,
  allEvents,
  busy,
  jump,
  traceRisk,
  graph,
  field,
  trace,
  review,
  event,
  select,
}: {
  taskId: string;
  run?: Run;
  allEvents: Event[];
  busy: boolean;
  jump: (value: Jump) => void;
  traceRisk: (path: string[], id: string) => void;
  graph: Graph;
  field?: string;
  trace: (field: string) => void;
  review?: Review;
  event?: Event;
  select: (id: string) => void;
}) {
  const byId = new Map(graph.events.map((e) => [e.id, e]));
  const r = review?.report;
  const fullSnapshot = r?.root?.schemaVersion === 3;
  const external = allEvents[0]?.output.flow === "external";
  return (
    <aside className="inspector" id="evidence" tabIndex={-1}>
      <div className="inspector-top">
        <h2>
          <ShieldCheck />
          证据检查器
        </h2>
        <nav aria-label="证据导航">
          {r && <a href="#verdict">核验结果</a>}
          {r && Object.keys(r.parameterPaths).length > 0 && (
            <a href="#parameter-paths">参数来源</a>
          )}
          {allEvents.some(
            (e) =>
              e.eventType === "INGEST" && e.sourceType === "EXTERNAL_UNTRUSTED",
          ) && <a href="#forward">外部输入</a>}
          {event && <a href="#event-detail">事件详情</a>}
        </nav>
      </div>
      <div className="tip">
        {!r ? (
          "最新任务日志 · 尚未核验"
        ) : r.reconstructionStatus === "INVALID" ? (
          (fullSnapshot ? "任务核验失败" : "前缀核验失败") + " · 关系仅供排查"
        ) : fullSnapshot ? (
          <>
            复验目标 #{r.current.eventNo} {r.current.agentId}
            <p>完整任务快照 · 截至 #{r.executionTimeline.at(-1)?.eventNo}</p>
          </>
        ) : (
          "历史前缀 · 截至 #" + r.current.eventNo + " " + r.current.agentId
        )}
        {r?.current?.schemaVersion === 1 && (
          <p>旧版证据只读，输入仅保留调用者。</p>
        )}
      </div>
      {!review && (
        <p className="tip">
          {graph.events.some(isTraceTarget)
            ? "点击「重建调用链」，核对历史签名、数据来源与授权状态。"
            : "无关键申请，点击节点查看原始输入、返回或失败。"}
        </p>
      )}

      {review && (
        <Verdict
          review={review}
          byId={byId}
          select={select}
          execution={run?.executions?.find(
            (e) => e.requestId === review.report.currentEventId,
          )}
        />
      )}
      {review && <RiskSignals review={review} byId={byId} trace={traceRisk} />}
      <ForwardSources
        taskId={taskId}
        events={allEvents}
        busy={busy}
        jump={jump}
        untrusted={review?.execution.fullHistoryVerified === false}
      />
      <TaskAudit
        taskId={taskId}
        external={external}
        lastEventId={allEvents.at(-1)?.id}
      />
      {r?.current && Object.keys(r.parameterPaths).length > 0 && (
        <ParameterPaths
          report={r}
          selected={event?.id}
          field={field}
          byId={byId}
          select={select}
          trace={trace}
        />
      )}
      {event && (
        <EventDetail
          key={event.id}
          event={event}
          graph={graph}
          report={r}
          byId={byId}
          trace={trace}
          select={select}
        />
      )}
    </aside>
  );
}
