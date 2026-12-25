import { Signer } from "../features/agents/Agents";
import { evidenceText } from "../../../shared/src/authorization";
import { flushSync } from "react-dom";
import { ExecutionBasis } from "./ExecutionBasis";
import { typeText } from "./Evidence";
import { caption, summary, TraceLink } from "./ExecutionPoints";
import { FieldTable } from "./Fields";
import type {
  Evidence,
  EventReport,
  RelationKind,
} from "../../../shared/src/model";
import { isCall, role } from "./traceLayout";
import {
  actionName,
  agentName,
  callState,
  fieldName,
  valueText,
} from "../../../shared/src/words";

const labels: Record<RelationKind, string> = {
  REQUEST_CONTEXT: "任务原文",
  AUTHORIZATION: "声明与授权",
  RUN: "运行凭证",
  CONFIRMS: "直接确认的申请",
  INVOCATION: "调用",
  RETRY_OF: "重试前的尝试",
  PROVIDED: "已转交",
  UNUSED: "提供但未用",
  DATA: "使用",
  DECISION: "决策输入",
  SELECTED: "已选中",
  EXECUTION: "执行申请",
  EXECUTION_BASIS: "执行依据",
  QUERY: "查询的申请",
  ACKNOWLEDGEMENT: "确认登记",
  CONFLICT: "涉及申请",
};

export function TraceDetail({
  v,
  event: e,
  visible,
  pick,
}: {
  v: EventReport;
  event: Evidence;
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

  const links = new Map<string, string[]>();
  for (const edge of t.relations) {
    if (edge.target !== e.id) continue;
    links.set(edge.source, [
      ...(links.get(edge.source) ?? []),
      labels[edge.kind],
    ]);
  }
  const jump = (x: Evidence) => (
    <button className="jump" key={x.id} onClick={() => pick(x.id)}>
      #{x.eventNo} {typeText(x.eventType)}
    </button>
  );
  return (
    <section className="panel" id="trace-detail">
      <h2 tabIndex={-1}>证据详情 · {role(v, e.id)}</h2>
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
      <label>
        查看事件
        <select value={e.id} onChange={(ev) => pick(ev.target.value)}>
          {v.events
            .filter((x) => visible.includes(x) || x === e)
            .map((x) => (
              <option key={x.id} value={x.id}>
                {caption(x)}
              </option>
            ))}
        </select>
      </label>
      <b>{caption(e)}</b>
      <p>{summary(v, e)}</p>
      <ExecutionBasis view={v} event={e} pick={pick} />
      {e.id !== v.currentEventId && <TraceLink view={v} event={e} />}
      {e.originalRequest && <p>{e.originalRequest}</p>}
      {declaration && <p>声明目标 · {declaration.declaration.goal}</p>}
      {e.authorization && (
        <p>
          授权动作 ·{" "}
          {e.authorization.grant.actions.map(actionName).join("、") || "仅查询"}
        </p>
      )}
      <dl className="record">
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
        {Array.from(links, ([id, names]) => {
          const x = v.events.find((y) => y.id === id)!;
          return (
            <div key={id}>
              <dt>{names.join("、")}</dt>
              <dd>
                {jump(x)} · {agentName(x.agentId)}
              </dd>
            </div>
          );
        })}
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
      {e.lineage?.length ? (
        <div className="scroll">
          <FieldTable
            view={v}
            event={e}
            pick={locate}
            focus={v.currentEventId}
          />
        </div>
      ) : null}
      <details>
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
