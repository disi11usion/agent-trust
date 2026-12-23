import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../../lib/api";

type Rejection = {
  attempt: {
    attemptId: string;
    agentId: string;
    action: string;
    reasonCode: string;
    authorizationVersion: number | null;
    occurredAt: string;
  };
  rejectionStage: string;
  signatureStatus: string;
  callerStatus: string;
  authorizationStatus: string;
};
type Call = {
  attemptId: string;
  agentId: string;
  toolName: string | null;
  toolStatus: string | null;
  startKind: string;
};
const reasons: Record<string, string> = {
  ACTION_OUTSIDE_AUTHORIZATION: "超出授权范围",
  ROLE_ACTION_MISMATCH: "角色与动作不匹配",
  INVALID_DELEGATION: "委托无效",
  INVALID_INVOCATION_CONTEXT: "调用上下文无效",
};
const statuses: Record<string, string> = {
  UNKNOWN: "已受理，执行情况未知",
  RETURNED: "已返回",
  FAILED: "失败",
  INVALID_RESULT: "结果无效",
  NO_STOCK: "缺货",
  NO_QUOTE: "未提供报价",
  RESULT_UNKNOWN: "未能确认结果",
  TIMEOUT: "超时",
  LEGACY: "旧记录，无法核实参数绑定",
};
function verified(value: string) {
  return value === "VERIFIED" ? "已核实" : "无法核实";
}

export function TaskAudit({
  taskId,
  pending = false,
  external = false,
  lastEventId,
}: {
  taskId: string;
  pending?: boolean;
  external?: boolean;
  lastEventId?: string;
}) {
  const [open, setOpen] = useState(false);
  const base = "/tasks/" + taskId;
  const rejected = useQuery({
    queryKey: ["rejections", taskId, pending],
    queryFn: () => api<Rejection[]>(base + "/rejected-attempts"),
    retry: false,
  });
  const calls = useQuery({
    queryKey: ["calls", taskId, pending, external ? lastEventId : undefined],
    queryFn: () => api<Call[]>(base + "/calls"),
    enabled: open,
    retry: false,
  });
  const tools = calls.data?.filter((row) => row.toolName);
  return (
    <>
      {rejected.isError ? (
        <p role="alert">无法核实独立拒绝记录。</p>
      ) : (
        rejected.data?.map((row) => {
          const a = row.attempt;
          return (
            <section className="audit-rejection" key={a.attemptId}>
              <h3>
                独立审计证据 ·{" "}
                {row.rejectionStage === "BEFORE_ACCEPT"
                  ? "受理前拒绝"
                  : row.rejectionStage}
              </h3>
              <p>
                {a.agentId} · {a.action} ·{" "}
                {a.authorizationVersion
                  ? "授权 v" + a.authorizationVersion
                  : "授权版本未知"}
              </p>
              <p>
                {reasons[a.reasonCode]}（{a.reasonCode}）
              </p>
              <p>
                签名{verified(row.signatureStatus)} · 上游事件
                {verified(row.callerStatus)} · 授权
                {verified(row.authorizationStatus)}
              </p>
              {row.callerStatus !== "VERIFIED" && (
                <p>仅能核实平台观察到这次尝试，上游内容可能已回滚。</p>
              )}
              <p>
                {new Date(a.occurredAt).toLocaleString("zh-CN")} · 未进入主链
              </p>
            </section>
          );
        })
      )}
      <details
        className="tool-audit"
        onToggle={(e) => setOpen(e.currentTarget.open)}
      >
        <summary>任务工具调用记录</summary>
        <p>
          {external
            ? "全任务 · 平台记录，商户侧结果以签名回执和对账为准。"
            : "全任务 · 平台观察，未取得工具侧独立回执。"}
        </p>
        {calls.isError ? (
          <p role="alert">调用历史未通过核验或读取失败。</p>
        ) : calls.isPending ? (
          <p>正在核验…</p>
        ) : !tools?.length ? (
          <p>没有可核实的工具记录。</p>
        ) : (
          tools.map((row) => (
            <div key={row.attemptId}>
              <b>
                {row.agentId} · {row.startKind === "RETRY" ? "重试" : "受理"}
              </b>
              <p>
                {row.toolName} · {statuses[row.toolStatus ?? ""] ?? "未知"}
              </p>
              <p>尝试 {row.attemptId}</p>
            </div>
          ))
        )}
      </details>
    </>
  );
}
