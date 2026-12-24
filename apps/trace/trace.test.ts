import { test, expect } from "bun:test";
import { traceApp } from "./app";
const base = {
  query: "http://localhost:19110",
  port: 19111,
  origin: "http://127.0.0.1:5173",
  token: "f".repeat(64),
};
const viewer = "a".repeat(64);
test("only GET and the viewer cookie can select a subject", async () => {
  const app = traceApp(base, async (url, init) => {
    expect(url).toBe(base.query + "/v1/query/tasks");
    expect(init.headers).toEqual({
      Authorization: "Bearer " + base.token,
      "X-Subject": viewer,
    });
    return Response.json([{ id: "ok" }]);
  });
  const path = "/trace-api/tasks";
  const headers = { Cookie: "agent_trust_viewer=" + viewer };
  expect(
    (
      await app.request(path, {
        headers: { Cookie: "agent_trust_owner=" + viewer },
      })
    ).status,
  ).toBe(401);
  for (const method of ["POST", "HEAD", "PATCH", "DELETE", "PUT", "OPTIONS"])
    expect((await app.request(path, { headers, method })).status).toBe(405);
  const res = await app.request(path, { headers });
  expect(await res.json()).toEqual([{ id: "ok" }]);
  expect(res.headers.has("set-cookie")).toBe(false);
  expect(res.headers.get("cache-control")).toContain("no-store");
});
