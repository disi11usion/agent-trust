import type { Base } from "./guard";
export type Send = (url: string, init: RequestInit) => Promise<Response>;
export const unavailable = () =>
  Response.json({ reason: "PLATFORM_UNAVAILABLE" }, { status: 503 });
export async function platform(response: Response) {
  const bytes = await response.arrayBuffer();
  if (
    response.status === 401 ||
    (response.status === 403 &&
      new TextDecoder().decode(bytes).includes('"IDENTITY"'))
  ) {
    console.error("Platform rejected application identity");
    return Response.json({ reason: "IDENTITY" }, { status: 502 });
  }
  return new Response(bytes, {
    status: response.status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "private, no-store",
    },
  });
}
export async function query(
  config: Base,
  path: string,
  url: string,
  owner: string | undefined,
  send: Send,
) {
  if (path !== "agents" && !owner)
    return Response.json([], { status: path === "tasks" ? 200 : 400 });
  if (
    !/^(agents|tasks|tasks\/[0-9a-f-]{36}\/(graph|intent-view|view|checkpoint|reconciliation)|events\/[0-9a-f-]{36}\/trace-report)$/.test(
      path,
    )
  )
    return new Response(null, { status: 404 });
  const params = new URL(url).searchParams;
  const field = new URLSearchParams();
  if (path.endsWith("trace-report"))
    for (const key of ["field", "fieldEvent"])
      if (params.has(key)) field.set(key, params.get(key)!);
  const destination =
    config.query +
    "/v1/query/" +
    path.replace(/\/(graph|intent-view)$/, "/view") +
    (field.size ? "?" + field : "");
  try {
    return await platform(
      await send(destination, {
        headers: {
          Authorization: "Bearer " + config.token,
          ...(owner ? { "X-Subject": owner } : {}),
        },
        redirect: "error",
        signal: AbortSignal.timeout(10000),
      }),
    );
  } catch {
    return unavailable();
  }
}
