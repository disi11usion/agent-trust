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
  if (!response.ok)
    throw Error("请求失败（" + response.status + "），请检查服务和任务状态。");
  const text = await response.text();
  return JSON.parse(text || "null");
}
