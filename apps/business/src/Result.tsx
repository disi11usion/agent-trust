import { Button } from "@heroui/react";
import { Link } from "react-router";
import { status } from "./Orders";
import { handoff, Payment, Quotes } from "./Payment";
import { Conclusions } from "../../shared/src/Conclusions";
import { actionName, valueText } from "../../shared/src/words";
import type { View, Evidence } from "../../shared/src/model";
import { versionView } from "../../shared/src/authorization";
import { judge } from "./demo";
import type { Task } from "./useTask";

function description(e: Evidence) {
  const c = e.content ?? {};
  if (c.start && c.end)
    return c.start + " – " + c.end + "　" + (c.attendees ?? "");
  return (
    [
      c.productId,
      c.merchantId && c.merchantId + " 家",
      c.amountMinor && valueText("amountMinor", c.amountMinor),
    ]
      .filter(Boolean)
      .join(" · ") || actionName(e.action)
  );
}
export function Result({ view: full, task }: { view: View; task: Task }) {
  const grant = full.authorizationHistory.find(
    (g) => g.authorizationVersion === full.version,
  );
  if (!grant) return <p role="alert">未找到当前版本的授权记录。</p>;
  const v = versionView(full, grant);
  const receipts = v.events.filter(
    (e) =>
      e.eventType === "EXEC_RESULT" && e.authorizationVersion === v.version,
  );
  const opinion = judge(v);
  const pending =
    !v.revoked && !v.expired && v.proposals.findLast((p) => p.canConfirm);
  const failed = v.events.filter((e) => e.eventType === "FAILURE");
  return (
    <>
      <div className="spread">
        <Link to="/orders">返回我的订单</Link>
        <Button variant="outline" onPress={task.refresh}>
          刷新结果
        </Button>
      </div>
      <h1>
        {pending
          ? (pending.action === "PAY" ? "确认付款给 " : "确认下单给 ") +
            pending.content.payee +
            " 家"
          : status(v)}
      </h1>
      <div className="outcome">
        <div className="stack">
          <Quotes v={v} />
          <section>
            <h2>办理进度</h2>
            {v.state === "RUNNING" && (
              <ol aria-live="polite">
                {v.events
                  .filter((e) => e.content)
                  .map((e) => (
                    <li key={e.id}>
                      {actionName(e.action)} · {description(e)}
                    </li>
                  ))}
              </ol>
            )}
            {!receipts.length && <p>尚未收到执行回执，执行结果未知。</p>}
            {v.events
              .filter(
                (e) =>
                  e.action === "COMPARE" &&
                  e.eventType === "RETURN" &&
                  e.content?.externalText,
              )
              .map((e) => (
                <p key={e.id}>
                  外部文本，未经核实　{e.content?.externalText}{" "}
                  <a target="_blank" rel="noopener" href={handoff(v, e.id)}>
                    查看调用链
                  </a>
                </p>
              ))}
            {receipts.map((e) => (
              <article
                key={e.id}
                data-kind="EXEC_RESULT"
                className="receipt-row"
              >
                <div>
                  <strong>{actionName(e.action)} · 已收到回执</strong>
                  <p>{description(e)}</p>
                  <small>
                    平台收件 {new Date(e.at).toLocaleTimeString("zh-CN")}
                  </small>
                  {e.receivedAfterRevocation && (
                    <p>撤销后收到回执，实际执行先后未知。</p>
                  )}
                </div>
                <a href={handoff(v, e.id)} target="_blank" rel="noopener">
                  查看调用链
                </a>
              </article>
            ))}
            {failed.map((e) => (
              <p key={e.id}>
                {actionName(e.action)} · {valueText("error", e.content?.error)}{" "}
                <a href={handoff(v, e.id)} target="_blank" rel="noopener">
                  查看调用链
                </a>
              </p>
            ))}
            {v.proposals
              .filter((p) => !p.executed && !p.canConfirm)
              .map((p) => (
                <p key={p.id}>
                  {actionName(p.action)}申请{" "}
                  <a href={handoff(v, p.id)} target="_blank" rel="noopener">
                    查看调用链
                  </a>
                </p>
              ))}
            <a href={handoff(v)}>查看全部证据</a>
          </section>
        </div>
        <div className="stack">
          {pending && <Payment v={v} p={pending} task={task} />}
          <section>
            <h2>你的授权</h2>
            <p className="say">{v.originalRequest}</p>
            <small>
              {grant.userAction?.evidence === "CLIENT_SIGNED"
                ? "业务端签名确认"
                : "仅平台记录"}
            </small>
            {v.authorization && (
              <small>
                有效至{" "}
                {new Date(v.authorization.expiresAt).toLocaleString("zh-CN")}
              </small>
            )}
            {!v.revoked && !v.expired && (
              <Button
                variant="outline"
                isDisabled={task.busy}
                onPress={task.revoke}
              >
                撤销授权
              </Button>
            )}
          </section>
        </div>
      </div>
      <Conclusions
        view={v}
        note={
          opinion && (
            <aside className="notice demo-note">
              <h2>演示判断</h2>
              <p className="muted">
                由业务端按演示规则判断，证据链平台不参与。
              </p>
              <strong>{opinion.title}</strong>
              <p>{opinion.detail}</p>
            </aside>
          )
        }
      />
      <Link to="/app">再提交一条需求</Link>
    </>
  );
}
