import { verificationError } from "../../../shared/src/verificationError";
export async function api<T>(path: string): Promise<T> {
  const response = await fetch("/trace-api/" + path, { cache: "no-store" });
  if ([422, 503].includes(response.status))
    throw await verificationError(response);
  if (!response.ok)
    throw Error(
      (
        {
          401: "请从业务端打开",
          409: "声明或申请已变化，请刷新后核对。",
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
