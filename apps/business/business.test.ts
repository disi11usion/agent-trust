import { test, expect } from "bun:test";
import { createApp } from "./app";
import { generateKeyPairSync } from "node:crypto";
import { limits, validateOrigin } from "../shared/guard";
const origin = "http://127.0.0.1:5173";
const config = {
  origin,
  traceOrigin: "http://127.0.0.1:5174",
  port: 5173,
  query: "http://localhost:1234",
  token: "a".repeat(64),
  intake: "http://localhost:19100",
  runner: "http://127.0.0.1:19123",
  entry: "A",
  agent: "B",
  key: generateKeyPairSync("ed25519").privateKey,
};
const raw = Buffer.from(' { "wire": "凭证" }\n');
function request(
  app: ReturnType<typeof createApp>,
  headers: Record<string, string> = {},
  body = raw,
  method = "POST",
  url = "/api/runs",
) {
  return app.request(origin + url, {
    method,
    headers: {
      "content-type": "application/json",
      cookie: "private",
      origin,
      ...headers,
    },
    body: method === "POST" ? body : undefined,
  });
}
test("strict origins and UTC limits across sessions", () => {
  for (const invalid of [
    "http://localhost",
    "https://example.com/api",
    "https://user@example.com",
    "*",
  ])
    expect(() => validateOrigin(invalid)).toThrow();
  const wait = limits();
  for (let m = 0; m < 6; m++) {
    for (let i = 0; i < 5; i++) expect(wait("client", true, m * 60)).toBe(0);
    expect(wait("client", true, m * 60)).toBeGreaterThan(0);
  }
  expect(wait("client", true, 360)).toBe(86040);
  expect(wait("other", true, 360)).toBe(0);
  expect(wait("client", false, 360)).toBe(0);
  expect(wait("client", true, 86400)).toBe(0);
});
test("rejects wrong origins, routes, methods, types and oversized bodies", async () => {
  let calls = 0;
  const app = createApp(config, async () => {
    calls++;
    return Response.json({});
  });
  for (const value of [
    "",
    "null",
    "http://127.0.0.1:5174",
    "http://elsewhere:5173",
  ])
    expect((await request(app, { origin: value })).status).toBe(403);
  expect((await request(app, {}, raw, "GET")).status).toBe(405);
  expect((await request(app, {}, raw, "POST", "/api/other")).status).toBe(404);
  expect((await request(app, { "content-type": "text/plain" })).status).toBe(
    415,
  );
  expect((await request(app, { "content-length": "16385" })).status).toBe(413);
  expect(
    (await request(app, {}, Buffer.concat([Buffer.alloc(16384), raw]))).status,
  ).toBe(413);
  expect(calls).toBe(0);
});
test("only raw bytes reach the fixed runner, 60 per minute", async () => {
  let calls = 0;
  const app = createApp(config, async (url, init) => {
    expect(url).toBe(config.runner + "/v1/runs");
    expect(init).toMatchObject({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      redirect: "error",
    });
    expect(init.headers).toEqual({ "Content-Type": "application/json" });
    expect(Buffer.from(init.body as Uint8Array)).toEqual(raw);
    calls++;
    return Response.json({ accepted: true }, { status: 202 });
  });
  for (let i = 0; i < 60; i++) expect((await request(app)).status).toBe(202);
  expect((await request(app)).status).toBe(429);
  expect(calls).toBe(60);
});
test("only accepts declared on HTTP 200", async () => {
  let first = true;
  const app = createApp(config, async () => {
    const r = Response.json(first ? { declared: true } : { accepted: true });
    first = false;
    return r;
  });
  expect((await request(app)).status).toBe(200);
  expect((await request(app)).status).toBe(502);
});
test("validate before signing and retry identical bytes once", async () => {
  const bodies: unknown[] = [];
  const app = createApp(config, async (_, init) => {
    bodies.push(init.body);
    throw new DOMException("timeout", "TimeoutError");
  });
  const submit = (data: object) =>
    request(app, {}, Buffer.from(JSON.stringify(data)), "POST", "/api/tasks");
  expect(
    (await submit({ originalRequest: "a", domain: "unknown" })).status,
  ).toBe(400);
  expect((await submit({ originalRequest: "a" })).status).toBe(503);
  expect(bodies).toHaveLength(2);
  expect(bodies[0]).toBe(bodies[1]);
});
test("preserves the HttpOnly session on platform responses", async () => {
  const app = createApp(config, async () => Response.json({ taskId: "test" }));
  const response = await request(
    app,
    {},
    Buffer.from('{"originalRequest":"a"}'),
    "POST",
    "/api/tasks",
  );
  expect(response.headers.get("set-cookie")).toContain("agent_trust_owner=");
  expect(response.headers.get("set-cookie")).toContain("HttpOnly");
});
test("invalid mandates preserve the runner's unauthorized status", async () => {
  const app = createApp(
    config,
    async () => new Response(null, { status: 401 }),
  );
  expect((await request(app)).status).toBe(401);
});
test("only the handoff form carries the subject", async () => {
  const token = "c".repeat(64);
  const { subject } = await import("./sign");
  const app = createApp(config, async (_, init) => {
    expect(new Headers(init.headers).get("X-Subject")).toBe(subject(token));
    return Response.json([]);
  });
  const response = await app.request("/api/tasks", {
    headers: { cookie: "agent_trust_owner=" + token },
  });
  expect(response.status).toBe(200);
  const cookies = response.headers.getSetCookie();
  expect(cookies).toHaveLength(1);
  expect(cookies.find((c) => c.startsWith("agent_trust_owner="))).toContain(
    "agent_trust_owner=" + token + ";",
  );
  const path = "/api/handoff?task=" + crypto.randomUUID();
  expect((await app.request(path)).status).toBe(401);
  const page = await app.request(path, {
    headers: { cookie: "agent_trust_owner=" + token },
  });
  expect(page.headers.get("cache-control")).toContain("no-store");
  expect(page.headers.get("referrer-policy")).toBe("strict-origin");
  const html = await page.text();
  expect(html).toContain(subject(token));
  expect(html).not.toContain(token);
  expect(html).toContain("http://127.0.0.1:5174/trace-api/session");
});
