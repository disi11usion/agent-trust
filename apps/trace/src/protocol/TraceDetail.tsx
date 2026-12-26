import type { ReactNode } from "react";
import { EventIcon } from "./EventIcon";
import { Signer } from "../features/agents/Agents";
import { evidenceText } from "../../../shared/src/authorization";
import { TraceRelations } from "./TraceRelations";
import { flushSync } from "react-dom";
import { ExecutionBasis } from "./ExecutionBasis";
import { typeText } from "./Evidence";
import { caption, summary, TraceLink } from "./ExecutionPoints";
import { FieldTable } from "./Fields";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { isCall, role } from "./traceGroups";
import {
  actionName,
  agentName,
  callState,
  fieldName,
  valueText,
} from "../../../shared/src/words";

export function TraceDetail({
  v,
  event: e,
  authority,
  visible,
  pick,
}: {
  v: EventReport;
  event: Evidence;
  authority: ReactNode;
  visible: Evidence[];
  pick: (id: string) => void;
}) {
  const t = v.backwardTrace;
  const focus = v.events.find((x) => x.id === t.focusEventId)!;
  const basis = v.events.find(
    (x) => x.id === focus.executionBinding?.verdictEventId,
  );
  const locate = (id: string) => {
    // Commit the detail before focusing it so a later key press keeps its target.
    flushSync(() => pick(id));
    const heading = document.querySelector<HTMLElement>("#trace-detail h2");
    heading?.focus({ preventScroll: true });
    heading?.scrollIntoView({ block: "start" });
  };
  const group = isCall(e)
    ? v.events.filter((x) => isCall(x) && x.attemptId === e.attemptId)
    : [];
  const call = group.find((x) => x.eventType === "ACCEPT");
  const declaration = v.declarations.find(
    (d) => d.digest === e.declarationDigest,
  );

  const jump = (x: Evidence) => (
    <button className="jump" key={x.id} onClick={() => pick(x.id)}>
      #{x.eventNo} {typeText(x.eventType)}
    </button>
  );
  const amount = e.lineage?.find(
    (x) => x.field === "amountMinor" && !x.sensitive,
  )?.actual;
  return (
    <section id="trace-detail">
      <h2 className="sr-only" tabIndex={-1}>
        证据详情 · {role(v, e.id)}
      </h2>
      {focus !== e && (
        <div className="button-row">
          <button className="jump" onClick={() => locate(focus.id)}>
            返回起点 #{focus.eventNo}
          </button>
          {basis && basis !== e && (
            <button className="jump" onClick={() => locate(basis.id)}>
              起点执行依据 #{basis.eventNo}
            </button>
          )}
        </div>
      )}
      <div className="event-title">
        <EventIcon event={e} kind={call?.actionKind} />
        <div>
          <b>
            {e.eventType === "EXEC_RESULT"
              ? agentName(e.agentId) + actionName(e.action)
              : e.eventType === "RETURN"
                ? agentName(e.agentId)
                : typeText(e.eventType)}
          </b>
          <small>
            #{e.eventNo} · {role(v, e.id)} · {typeText(e.eventType)}
          </small>
        </div>
        <label className="event-picker">
          查看事件
          <select
            aria-label="查看事件"
            value={e.id}
            onChange={(ev) => pick(ev.target.value)}
          >
            {v.events
              .filter((x) => visible.includes(x) || x === e)
              .map((x) => (
                <option key={x.id} value={x.id}>
                  {caption(x)}
                </option>
              ))}
          </select>
        </label>
      </div>
      <b className="event-caption">{caption(e)}</b>
      {amount != null && (
        <div className="event-price">{valueText("amountMinor", amount)}</div>
      )}
      {e.eventType !== "EXEC_RESULT" && <p>{summary(v, e)}</p>}
      <ExecutionBasis view={v} event={e} pick={pick} />
      {e.id !== v.currentEventId && (
        <TraceLink view={v} event={e} from={v.currentEventId} />
      )}
      {e.originalRequest && <p>{e.originalRequest}</p>}
      {declaration && <p>声明目标 · {declaration.declaration.goal}</p>}
      {e.authorization && (
        <p>
          授权动作 ·{" "}
          {e.authorization.grant.actions.map(actionName).join("、") || "仅查询"}
        </p>
      )}
      <dl className="record primary-facts">
        <div>
          <dt>记录时间</dt>
          <dd>{new Date(e.at).toLocaleString("zh-CN")}</dd>
        </div>
        <div>
          <dt>消息签名</dt>
          <dd>
            {e.userAction ? (
              evidenceText(e.userAction)
            ) : e.messageSigner ? (
              <>
                <Signer
                  id={e.messageSigner}
                  label={agentName(e.messageSigner)}
                />
                {e.eventType === "VERDICT"
                  ? "查询，平台签发结论"
                  : "上报，平台签名入链"}
              </>
            ) : (
              "平台签名记录"
            )}
          </dd>
        </div>
      </dl>
      {e.lineage?.length ? (
        <details className="fact-fold">
          <summary>字段来源 · {e.lineage.length} 项</summary>
          <div className="scroll">
            <FieldTable
              view={v}
              event={e}
              pick={locate}
              focus={v.currentEventId}
            />
          </div>
        </details>
      ) : null}
      <details className="fact-fold">
        <summary>
          历史授权 ·{" "}
          {v.authorizationContext.authorizationVersion
            ? "第 " + v.authorizationContext.authorizationVersion + " 版"
            : "未关联"}
        </summary>
        {authority}
      </details>
      <details className="fact-fold">
        <summary>相关证据与调用关系</summary>
        <p>
          当前起点有 {t.ancestorEventIds.length} 条上游证据。
          {t.gaps.length ? "主路径存在证据缺口。" : "主路径未发现证据缺口。"}
        </p>
        {!v.driftAnalysis.firstDrifts.length &&
          !v.driftAnalysis.boundaries.length &&
          !v.driftAnalysis.unlocalizedVerdict &&
          !v.driftAnalysis.callDifferences.length && (
            <p>未观察到字段偏移，仅核对已声明且可比较的依据。</p>
          )}
        <dl className="record">
          {call && (
            <>
              <div>
                <dt>登记调用</dt>
                <dd>
                  {agentName(call.agentId)} → {agentName(call.callee!)}
                </dd>
              </div>
              <div>
                <dt>调用核对</dt>
                <dd>{callState(call.state).label}</dd>
              </div>
            </>
          )}
          {e.effectiveAuthorizationVersion &&
            !["REQUEST", "DECLARE"].includes(e.eventType) && (
              <div>
                <dt>授权版本</dt>
                <dd>第 {e.effectiveAuthorizationVersion} 版</dd>
              </div>
            )}
          <TraceRelations view={v} event={e} jump={jump} />
          <div>
            <dt>事件摘要</dt>
            <dd>
              <code>{e.eventHash}</code>
            </dd>
          </div>
        </dl>
        {call?.differences?.map((d, i) => (
          <p key={i} className="bad">
            转交偏移 · {fieldName(d.field)} {valueText(d.field, d.expected)} →{" "}
            {valueText(d.field, d.actual)}
          </p>
        ))}
        {group.length > 0 && (
          <details open>
            <summary>同次调用的证据（{group.length}）</summary>
            <div className="button-row">{group.map(jump)}</div>
          </details>
        )}
      </details>
      <details className="fact-fold">
        <summary>原始事件与摘要</summary>
        <pre>{JSON.stringify(e, null, 2)}</pre>
        {declaration && <pre>{JSON.stringify(declaration, null, 2)}</pre>}
        <p>任务 {v.taskId}</p>
        <p>
          历史摘要 <code>{v.integrity.historyHash}</code>
        </p>
      </details>
      <small>使用与选择来自签名声明，无法证明智能体内部的思考过程。</small>
    </section>
  );
}
