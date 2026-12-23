import { Button } from "@heroui/react";
import { ScanLine, CreditCard, ShieldOff } from "lucide-react";
import { Choice } from "../../lib/Choice";
import type {
  Task,
  Graph,
  Event,
  Review,
  approvalCandidate,
} from "../../lib/model";
import { SCHEDULING } from "../setup/draft";
import { awaitingApproval, payable } from "../../lib/run";
import type { Outcome } from "../../lib/outcome";
import { Conclusion } from "./Conclusion";
import { RunStatus } from "./RunStatus";

const requestNames: Record<string, string> = {
  PAY: "付款申请",
  CREATE_ORDER: "下单申请",
  BOOK_MEETING: "预订申请",
};

export type TraceAction = "approve" | "rebuild" | "execute" | "pay" | "revoke";

export function TraceToolbar({
  task,
  graph,
  requests,
  current,
  review,
  committed,
  approval,
  outcome,
  inspect,
  busy,
  rebuilding,
  send,
  reset,
}: {
  task: Task;
  graph?: Graph;
  requests: Event[];
  current?: Event;
  review?: Review;
  committed?: Event;
  approval: ReturnType<typeof approvalCandidate>;
  outcome?: Outcome;
  inspect: (id: string) => void;
  busy: boolean;
  rebuilding: boolean;
  send: (action: TraceAction) => void;
  reset: (id: string) => void;
}) {
  const run = graph?.run;
  const waiting = run
    ? awaitingApproval(run)
    : task.status === "WAITING_APPROVAL";
  const revoked = graph?.events.some(
    (e) =>
      e.eventType === "REVOKE" &&
      e.authorizationVersion === current?.authorizationVersion,
  );
  const meeting = task.domainId === SCHEDULING;
  const compared =
    !run &&
    !meeting &&
    task.status === "COMPLETED" &&
    !task.paid &&
    !graph?.events.some((e) => e.eventType === "EXEC_REQ") &&
    graph?.events.at(-1);
  const booked = meeting && committed?.action === "BOOK_MEETING" && committed;
  return (
    <div className="trace-toolbar">
      <div className="trace-context">
        <span>{meeting ? "会议排期" : "采购比价"}</span>
        <code>#{task.id.slice(0, 8)}</code>
        {review && (
          <span>
            因果节点 {review.report.causalNodes.length} · 旁支{" "}
            {review.report.sideBranches.length}
          </span>
        )}
      </div>
      <h2>{review?.report.root?.output.request ?? task.originalRequest}</h2>
      {outcome && (
        <Conclusion
          outcome={outcome}
          deviation={graph?.events.find((e) => e.id === outcome.deviation)}
          select={inspect}
        />
      )}
      {run && <RunStatus run={run} />}
      {booked && (
        <p className="confirmation">
          已预订 · {booked.output.attendees.replaceAll(",", "、")}{" "}
          {booked.output.start}～{booked.output.end}
        </p>
      )}
      {meeting && task.status === "COMPLETED" && !booked && (
        <p className="tip">预订结果尚未核验</p>
      )}
      {compared ? (
        <p className="confirmation">
          比价完成 · 商户 {compared.output.merchantId}　¥
          {(Number(compared.output.amountMinor) / 100).toFixed(2)}
          ，未下单
        </p>
      ) : (
        <>
          {!run &&
            current?.authorizationVersion === 2 &&
            current.action === "PAY" &&
            task.status === "RUNNING" &&
            !revoked && (
              <p className="confirmation">
                v2 下单重验已通过，等待模拟付款。选择 v1
                下单申请可回查原始裁决。
              </p>
            )}
          {waiting && (
            <div className="confirmation waiting">
              <b>待人工确认</b>
              {approval ? (
                <>
                  <p>
                    商户 {approval.values.merchantId} · 机械键盘{" "}
                    {approval.values.productId} × {approval.values.quantity}
                    ，收款方 {approval.values.payee}
                  </p>
                  <p>
                    授权 v2 将替换 v1，预算为 {approval.values.currency}{" "}
                    {(Number(approval.values.amountMinor) / 100).toFixed(2)}
                    {run
                      ? "。重新询价，核验新的下单申请。"
                      : "。有效期 1 小时，重新比价通过后下单，限一次模拟付款。"}
                  </p>
                </>
              ) : (
                <p>
                  {review
                    ? "无法确认，请检查授权时效和证据。"
                    : "请先重建调用链，核对报价和授权。"}
                </p>
              )}
            </div>
          )}
          <div className="actions">
            <Choice
              label="关键执行事件"
              compact
              options={Object.fromEntries(
                requests.map((e) => [
                  e.id,
                  "#" +
                    e.eventNo +
                    " v" +
                    e.authorizationVersion +
                    " " +
                    (e.eventType === "FAILURE"
                      ? "调用失败 · " + e.agentId
                      : (requestNames[e.action] ?? e.action)),
                ]),
              )}
              value={current?.id ?? ""}
              busy={busy}
              change={reset}
            />
            <Button
              isPending={rebuilding}
              isDisabled={!current || busy}
              onPress={() => send("rebuild")}
            >
              <ScanLine size={16} />
              重建调用链
            </Button>
            {approval && (
              <Button isDisabled={busy} onPress={() => send("approve")}>
                {run ? "补充确认并重验" : "确认购买并重验"}
              </Button>
            )}
            {run && payable(run) && (
              <Button isDisabled={busy} onPress={() => send("pay")}>
                <CreditCard size={16} />
                确认模拟付款
              </Button>
            )}
            {(run
              ? run.state !== "REVOKED"
              : waiting &&
                current?.eventType === "EXEC_REQ" &&
                current.schemaVersion === 2) && (
              <Button
                variant="outline"
                isDisabled={busy}
                onPress={() => send("revoke")}
              >
                撤销授权
              </Button>
            )}
            {!run &&
              task.status === "RUNNING" &&
              current?.eventType === "EXEC_REQ" &&
              current.schemaVersion === 2 &&
              current?.action === "PAY" && (
                <>
                  <Button
                    variant="secondary"
                    isDisabled={
                      busy || (!!review && review.rules.status !== "MATCH")
                    }
                    onPress={() => send("execute")}
                  >
                    <CreditCard size={16} />
                    {revoked ? "检验撤销拦截" : "执行模拟付款"}
                  </Button>
                  {!revoked && (
                    <Button
                      className="bad"
                      variant="ghost"
                      isDisabled={busy}
                      onPress={() => send("revoke")}
                    >
                      <ShieldOff size={16} />
                      撤销授权
                    </Button>
                  )}
                </>
              )}
          </div>
        </>
      )}
    </div>
  );
}
