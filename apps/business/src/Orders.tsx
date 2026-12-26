import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Link } from "react-router";
import { api } from "./api";
import type { View } from "../../shared/src/model";
import { versionView } from "../../shared/src/authorization";
import { valueText } from "../../shared/src/words";

export function status(v: View) {
  const receipt = v.events.findLast((e) => e.eventType === "EXEC_RESULT");
  const pending = v.proposals.findLast((p) => p.canConfirm);
  if (pending && !v.revoked && !v.expired)
    return pending.action === "PAY" ? "待确认付款" : "待确认下单";
  if (v.proposals.some((p) => p.executionStatus === "CONFLICT"))
    return "回执冲突，执行结果未知";
  if (receipt?.action === "EXEC_PAY") return "已付款";
  if (receipt?.action === "EXEC_BOOK") return "已预约";
  if (v.revoked) return "授权已撤销";
  if (v.expired) return "授权已过期";
  if (!v.version) return "待授权";
  if (v.state !== "ENDED")
    return v.state === "INTERRUPTED" ? "办理中断" : "办理中";
  if (receipt) return "已接单，未见付款回执";
  if (v.proposals.length) return "未见回执，执行结果未知";
  return v.events.at(-1)?.output.status === "FAILED" ? "办理失败" : "已查询";
}
function Row({ id, text }: { id: string; text: string }) {
  const query = useQuery({
    queryKey: ["order", id],
    refetchInterval: ({ state }) =>
      state.data?.state === "RUNNING" && !state.error ? 3000 : false,
    queryFn: () => api<View>("tasks/" + id + "/intent-view"),
  });
  const full = query.error ? undefined : query.data;
  const grant = full?.authorizationHistory.find(
    (g) => g.authorizationVersion === full.version,
  );
  const v = full && grant ? versionView(full, grant) : full;
  const c = v?.proposals.at(-1)?.content;
  return (
    <tr>
      <td>
        <Link to={"/" + id}>{v?.originalRequest ?? text}</Link>
      </td>
      <td>
        {c?.start
          ? c.start + " 到 " + c.end
          : c?.amountMinor
            ? valueText("amountMinor", c.amountMinor)
            : "—"}
      </td>
      <td>{v ? status(v) : (query.error?.message ?? "核对中…")}</td>
      <td>
        {v?.events.length
          ? new Date(v.events[0].at).toLocaleString("zh-CN")
          : "—"}
      </td>
    </tr>
  );
}
export function Orders({ recent = false }) {
  const [page, go] = useState(0);
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<{ id: string; originalRequest: string }[]>("tasks"),
  });
  if (tasks.error) return <p role="alert">{tasks.error.message}</p>;
  if (!tasks.data?.length)
    return (
      <p className="muted">
        {tasks.isPending ? "正在读取订单…" : "当前浏览器暂无订单"}
      </p>
    );
  const size = recent ? 4 : 8;
  return (
    <>
      <table className="orders">
        <thead>
          <tr>
            {["订单", "金额或时段", "状态", "提交时间"].map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {tasks.data.slice(page * size, (page + 1) * size).map((t) => (
            <Row key={t.id} id={t.id} text={t.originalRequest} />
          ))}
        </tbody>
      </table>
      {!recent && tasks.data.length > size && (
        <div className="spread">
          <button disabled={!page} onClick={() => go(page - 1)}>
            上一页
          </button>
          <button
            disabled={(page + 1) * size >= tasks.data.length}
            onClick={() => go(page + 1)}
          >
            下一页
          </button>
        </div>
      )}
    </>
  );
}
