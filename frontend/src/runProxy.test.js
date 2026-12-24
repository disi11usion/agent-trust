import { afterEach, expect, test, vi } from "vitest";
import { Readable } from "node:stream";
import { runProxy } from "../runProxy.mjs";

afterEach(() => vi.unstubAllGlobals());
const origin = "http://127.0.0.1:5173";
const raw = Buffer.from(' { "wire": "凭证" }\n');

async function request(
  proxy,
  headers = {},
  body = [raw],
  method = "POST",
  url = "/run/v1/runs",
) {
  const req = Object.assign(Readable.from(body), {
    method,
    url,
    socket: { localPort: 5173 },
    headers: {
      host: "127.0.0.1:5173",
      origin,
      "content-type": "application/json",
      cookie: "private",
      ...headers,
    },
  });
  const res = { setHeader: vi.fn(), end: vi.fn() };
  await proxy(req, res, () => {
    throw Error("unexpected fallback");
  });
  expect(res.end).toHaveBeenCalled();
  return res.statusCode;
}
test("rejects incorrect origin, route, method, media type and oversized bodies including streamed bytes", async () => {
  const send = vi.fn();
  vi.stubGlobal("fetch", send);
  const proxy = runProxy(19101);
  for (const headers of [
    { origin: undefined },
    { origin: "null" },
    { origin: "http://127.0.0.1:5174" },
    { origin: "http://elsewhere:5173", host: "elsewhere:5173" },
  ])
    expect(await request(proxy, headers)).toBe(403);
  expect(await request(proxy, {}, [raw], "GET")).toBe(405);
  expect(await request(proxy, {}, [raw], "POST", "/run/other")).toBe(404);
  expect(await request(proxy, { "content-type": "text/plain" })).toBe(415);
  expect(await request(proxy, { "content-length": "16385" })).toBe(413);
  expect(await request(proxy, {}, [Buffer.alloc(16384), raw])).toBe(413);
  expect(send).not.toHaveBeenCalled();
});
test("bounds loopback traffic and forwards only raw bytes to the configured orchestrator", async () => {
  const send = vi.fn(async () =>
    Response.json({ accepted: true }, { status: 202 }),
  );
  vi.stubGlobal("fetch", send);
  const proxy = runProxy(19123);
  for (let i = 0; i < 60; i++) expect(await request(proxy)).toBe(202);
  expect(await request(proxy)).toBe(429);
  expect(send).toHaveBeenCalledTimes(60);
  expect(send).toHaveBeenCalledWith(
    "http://127.0.0.1:19123/v1/runs",
    expect.objectContaining({
      method: "POST",
      body: raw,
      headers: { "Content-Type": "application/json" },
      redirect: "error",
    }),
  );
});
test("forwards declaration success and rejects unrelated OK bodies", async () => {
  vi.stubGlobal(
    "fetch",
    vi
      .fn()
      .mockResolvedValueOnce(Response.json({ declared: true }))
      .mockResolvedValueOnce(Response.json({ accepted: true })),
  );
  const proxy = runProxy(19101);
  expect(await request(proxy)).toBe(200);
  expect(await request(proxy)).toBe(502);
});
