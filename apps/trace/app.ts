import { Hono } from "hono";
import { getCookie } from "hono/cookie";
import { guard, type Base } from "../shared/guard";
import { query, type Send } from "../shared/query";

export function traceApp(config: Base, send: Send = fetch) {
  const app = new Hono();
  app.get("/healthz", (c) => c.text("ok"));
  app.use("/trace-api/*", guard(config, true));
  app.get("/trace-api/*", async (c) => {
    const path = c.req.path.slice(11);
    const owner = getCookie(c, "agent_trust_viewer");
    if (path !== "agents" && (!owner || !/^[0-9a-f]{64}$/.test(owner)))
      return c.json({ reason: "VIEWER_REQUIRED" }, 401);
    return query(config, path, c.req.url, owner, send);
  });
  return app;
}
