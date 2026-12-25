import { handoff } from "./handoff";
import { Hono } from "hono";
import { getCookie, setCookie } from "hono/cookie";
import { randomBytes, type KeyObject } from "node:crypto";
import { guard, type Base } from "../shared/guard";
import { query, type Send } from "../shared/query";
import { operation, submit } from "./operations";
import { subject } from "./sign";

export type Config = Base & {
  traceOrigin: string;
  intake: string;
  runner: string;
  entry: string;
  agent: string;
  key: KeyObject;
};
const session = "agent_trust_owner";
async function run(config: Config, body: Buffer, ip: string, send: Send) {
  try {
    const headers: Record<string, string> = {
      "Content-Type": "application/json",
    };
    if (config.demo) {
      headers.Origin = config.origin;
      headers["X-Demo-Client"] = ip;
    }
    const res = await send(config.runner + "/v1/runs", {
      method: "POST",
      headers,
      body: new Uint8Array(body),
      redirect: "error",
      signal: AbortSignal.timeout(5000),
    });
    if (res.status === 200 && (await res.json()).declared === true)
      return Response.json({ declared: true });
    if (res.status === 202 && (await res.json()).accepted === true)
      return Response.json({ accepted: true }, { status: 202 });
    return new Response(null, {
      status: [
        400, 401, 403, 404, 409, 410, 413, 415, 422, 429, 500, 502, 503, 504,
      ].includes(res.status)
        ? res.status
        : 502,
    });
  } catch {
    return new Response(null, { status: 502 });
  }
}
export function createApp(config: Config, send: Send = fetch) {
  const app = new Hono<{ Variables: { issued: string } }>();
  app.get("/healthz", (c) => c.text("ok"));
  app.use("/api/*", guard(config));
  app.use("/api/*", async (c, next) => {
    await next();
    const token = getCookie(c, session) ?? c.get("issued");
    if (token && /^[a-f0-9]{64}$/.test(token)) {
      const options = {
        httpOnly: true,
        secure: !!config.demo,
        sameSite: "Strict" as const,
        maxAge: 86400 * (config.demo ? 1 : 7),
      };
      setCookie(c, session, token, { ...options, path: "/api" });
    }
  });
  app.get("/api/transfer", (c) =>
    c.body("document.forms[0].requestSubmit()", 200, {
      "Content-Type": "text/javascript",
    }),
  );
  app.get("/api/directory", (c) => c.redirect(config.traceOrigin + "/agents"));
  app.all("/api/*", async (c) => {
    const path = c.req.path.slice(5);
    let token = getCookie(c, session);
    if (token && !/^[0-9a-f]{64}$/.test(token)) return c.body(null, 401);
    if (c.req.method === "GET" && path === "handoff")
      return handoff(c, config.traceOrigin, token);
    if (
      c.req.method === "GET" &&
      !/^(?:agents|tasks|tasks\/[0-9a-f-]{36}\/(?:graph|intent-view))$/.test(
        path,
      )
    )
      return c.notFound();
    if (c.req.method === "GET")
      return query(
        config,
        path,
        c.req.url,
        token ? subject(token) : undefined,
        send,
      );
    const limit = path === "runs" ? 16384 : 32768;
    if (Number(c.req.header("Content-Length")) > limit)
      return c.body(null, 413);
    const raw = Buffer.from(await c.req.arrayBuffer());
    if (raw.length > limit) return c.body(null, 413);
    if (path === "runs")
      return run(config, raw, c.req.header("X-Demo-Client") ?? "", send);
    let op;
    try {
      op = operation(
        path,
        raw.length
          ? JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(raw))
          : {},
        config,
      );
    } catch {
      return c.body(null, 400);
    }
    if (!op) return c.body(null, 404);
    const fresh = !token;
    if (!token) {
      if (path !== "tasks") return c.body(null, 401);
      token = randomBytes(32).toString("hex");
    }
    c.res = await submit(config, op, subject(token), send);
    if (fresh) c.set("issued", token);
    return c.res;
  });
  return app;
}
