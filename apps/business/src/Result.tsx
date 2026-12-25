import { Button } from "@heroui/react";
import { Link } from "react-router";
import { Conclusions, Pending } from "../../shared/src/Conclusions";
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
export function Result({
  view: full,
  task,
  example,
}: {
  view: View;
  task: Task;
  example?: string;
}) {
  const grant = full.authorizationHistory.find(
    (g) => g.authorizationVersion === full.version,
  );
  if (!grant) return <p role="alert">未找到当前版本的授权记录。</p>;
  const v = versionView(full, grant);
  const receipts = v.events.filter(
    (e) =>
      e.eventType === "EXEC_RESULT" && e.authorizationVersion === v.version,
  );
  const trace = "/trace/" + v.taskId;
  return (
    <>
      <div className="head60">
        <h1>办理结果</h1>
        <Button variant="outline" onPress={task.refresh}>
          刷新结果
        </Button>
      </div>
      <section className="panel">
        <p className="say">{v.originalRequest}</p>
        <small>
          {grant.userAction?.evidence === "CLIENT_SIGNED"
            ? "业务端签名确认"
            : "仅平台记录"}
        </small>
        {!receipts.length && <p>尚未收到执行回执</p>}
        {receipts.map((e) => (
          <article key={e.id} data-kind="EXEC_RESULT" className="receipt-row">
            <div>
              <strong>{actionName(e.action)} · 已收到回执</strong>
              <h2>{description(e)}</h2>
            </div>
            <a href={trace + "?event=" + e.id}>查看调用链</a>
          </article>
        ))}
        <Pending view={v} busy={task.busy} again={task.again} />
        <div className="button-row">
          <a href={trace}>查看全部证据</a>
          {example && (
            <a href={"/cases/" + example + "/" + v.taskId}>查看分步讲解</a>
          )}
          {!v.revoked && (
            <Button
              variant="ghost"
              isDisabled={task.busy}
              onPress={task.revoke}
            >
              撤销授权
            </Button>
          )}
        </div>
      </section>
      <Conclusions view={v} note={judge(v)} />
      <Link to="/app">再提交一条需求</Link>
    </>
  );
}
