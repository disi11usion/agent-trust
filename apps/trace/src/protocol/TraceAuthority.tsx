import { AuthorizationPanel, GrantHeading } from "./AuthorizationPanel";
import { title, status, focusGrant } from "../../../shared/src/authorization";
import { timestamp } from "./ExecutionBasis";
import type { EventReport } from "../../../shared/src/model";
import { actionName, verdictText, timingText } from "../../../shared/src/words";

export function TraceAuthority({
  view: v,
  inspect,
}: {
  view: EventReport;
  inspect: (id: string) => void;
}) {
  const c = v.authorizationContext;
  const g = focusGrant(v);
  const current = v.authorizationHistory.at(-1);
  const get = (id?: string | null) => v.events.find((e) => e.id === id);
  const run = get(c.mandateEventId);
  const call = get(c.callEventId);
  const proposal = get(c.executionRequestEventId);
  const verdict = get(c.verdictEventId);
  const receipt = get(c.receiptEventId);
  const focus = get(c.focusEventId)!;
  const declaration = v.declarations.find((d) => d.eventId === focus.id);
  const jump = (id: string, label: string) => (
    <button key={id} className="jump" onClick={() => inspect(id)}>
      {label} #{get(id)!.eventNo}
    </button>
  );
  if (!g)
    return (
      <div className="panel grant-panel">
        <strong>该事件没有直接关联的授权</strong>
        <p>{get(c.userRequestEventId)?.originalRequest}</p>
        {declaration && (
          <>
            <p>
              声明 v{declaration.declaration.version} 尚未形成授权。
              {jump(declaration.userRequestEventId, "查看对应原文")}
            </p>
            <p>声明计划 · {declaration.declaration.plan.join("、")}</p>
          </>
        )}
        {current && (
          <details>
            <summary>当前任务背景 · {title(current)}</summary>
            <AuthorizationPanel view={v} grant={current} inspect={inspect} />
          </details>
        )}
      </div>
    );
  return (
    <section className="panel grant-panel">
      <div className="head60">
        <h2>
          <GrantHeading grant={g} />
        </h2>
        {current && current !== g && (
          <small>
            当前任务 · {title(current)} · {status(current)}
          </small>
        )}
      </div>
      <AuthorizationPanel view={v} grant={g} inspect={inspect} />
      {run?.mandate && (
        <>
          <div className="grant-links">
            <span>
              运行凭证来自{" "}
              {jump(
                run.id,
                run.eventType === "RECONFIRM" ? "再次确认" : "用户授权",
              )}
            </span>
            {call && jump(call.id, "调用登记")}
            {proposal &&
              jump(proposal.id, actionName(proposal.action) + "申请")}
          </div>
          {run.mandate.confirmedRequestEventId && (
            <p>
              {c.directConfirmationEventId
                ? "本次凭证直接确认了"
                : "本次沿用再次确认产生的凭证，用户直接确认的是"}
              {jump(run.mandate.confirmedRequestEventId, "申请")} ·{" "}
              {timestamp(run.at)}
            </p>
          )}
        </>
      )}
      {proposal?.application && (
        <div className="grant-links">
          {proposal.application.confirmationEventIds
            .filter((id) => id !== run?.id)
            .map((id) => jump(id, "该申请的再次确认"))}
          {verdict &&
            jump(verdict.id, "签名结论 " + verdictText(verdict.output.value))}
          {receipt && jump(receipt.id, "执行回执")}
          {focus.eventType === "RECONFIRM" && !receipt && (
            <span>
              未见使用此凭证的直接执行回执。
              {proposal.application.receiptEventId &&
                jump(
                  proposal.application.receiptEventId,
                  "同一申请通过其他凭证提交的回执",
                )}
            </span>
          )}
          {!proposal.application.verdictEventIds.length && (
            <span>未找到已签发的执行结论</span>
          )}
          {proposal.application.conflictEventIds.map((id) =>
            jump(id, "回执冲突"),
          )}
        </div>
      )}
      {receipt?.afterRevocation && (
        <p className="bad">撤销后收到回执。{timingText(receipt)}</p>
      )}
      {run?.mandate && (
        <details>
          <summary>凭证与执行时间</summary>
          <p>
            凭证编号 <code>{run.mandate.mandateId}</code>
          </p>
          <p>运行凭证截止 {timestamp(run.mandate.expiresAt)}</p>
          {run.mandate.requestHash && (
            <p>
              直接确认的申请摘要 <code>{run.mandate.requestHash}</code>
            </p>
          )}
          {call?.ticket && (
            <>
              <p>
                尝试编号 <code>{call.attemptId}</code>
              </p>
              <p>
                票据签发 {timestamp(call.ticket.issuedAt)} · 截止{" "}
                {timestamp(call.ticket.expiresAt)}
              </p>
            </>
          )}
          {verdict?.conclusion && (
            <p>
              当时签发的结论 {verdictText(verdict.output.value)} ·{" "}
              {timestamp(verdict.conclusion.issuedAt)} 至{" "}
              {timestamp(verdict.conclusion.expiresAt)}
            </p>
          )}
          {receipt?.executedAt && (
            <>
              <p>执行方报告的执行时间 {timestamp(receipt.executedAt)}</p>
              <p>平台收到回执 {timestamp(receipt.at)}</p>
            </>
          )}
        </details>
      )}
    </section>
  );
}
