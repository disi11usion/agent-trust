export async function api<T>(path: string, body?: object): Promise<T> {
  const response = await fetch(
    "/api" + path,
    body
      ? {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        }
      : {},
  );
  if (response.status === 429) {
    const seconds = Number(response.headers.get("Retry-After")) || 60;
    throw Error(`请求过于频繁，请在 ${Math.ceil(seconds / 60)} 分钟后重试。`);
  }
  if (response.status === 503) {
    const problem = await response.json().catch(() => null);
    if (problem?.code === "AUDIT_WRITE_FAILED")
      throw Error("拒绝证据写入失败，调用已阻止。");
  }
  if (!response.ok)
    throw Error("请求失败（" + response.status + "），请检查服务和任务状态。");
  const text = await response.text();
  return JSON.parse(text || "null");
}
