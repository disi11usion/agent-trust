import type { Permit } from "../../shared/src/model";
export async function api<T>(path: string, body?: unknown): Promise<T> {
  const response = await fetch(
    "/api/" + path,
    body === undefined
      ? {}
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        },
  );
  if (!response.ok)
    throw Error(
      (
        {
          503: "证据链平台暂不可用，请稍后重试。",
          409: "声明或申请已变化，请刷新后核对。",
          422: "证据复验失败，请勿执行。",
          403: "身份未登记或凭证已失效。",
          404: path.includes("trace-report?")
            ? "找不到该字段，请检查事件和字段名。"
            : path.startsWith("events/")
              ? "找不到事件，请检查事件编号和所有者会话。"
              : "找不到任务，请检查浏览器会话。",
        } as Record<number, string>
      )[response.status] ?? "请求未完成，请检查服务。",
    );
  const raw = await response.text();
  return JSON.parse(raw || "null");
}
export class HandoffError extends Error {
  constructor(public readonly status: number) {
    super(
      status === 422
        ? "入口不支持这条原文。可参考示例修改后重新提交。"
        : "凭证转交失败，请核对任务记录。",
    );
  }
}

export async function deliver(p: Permit) {
  const response = await fetch("/api/runs", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: Uint8Array.from(atob(p.mandate), (c) => c.charCodeAt(0)),
  });
  if (!response.ok) throw new HandoffError(response.status);
}
