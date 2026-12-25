import { Hono } from "hono";
import { session, target } from "../shared/navigation";
import { getCookie, setCookie } from "hono/cookie";
import { guard, type Base } from "../shared/guard";
import { query, type Send } from "../shared/query";

export function traceApp(config: Base, send: Send = fetch) {
  const app = new Hono();
  app.get("/healthz", (c) => c.text("ok"));
  app.use("/trace-api/*", guard(config, true));
  app.get("/trace-api/business", (c) =>
    c.redirect(
      config.origin +
        "/" +
        (target(new URL(c.req.url).searchParams)?.task ?? ""),
    ),
  );
  app.post("/trace-api/session", async (c) => {
    if (Number(c.req.header("Content-Length")) > 512) return c.body(null, 413);
    const raw = await c.req.text();
    if (raw.length > 512) return c.body(null, 413);
    const data = session(new URLSearchParams(raw));
    if (!data || new URL(c.req.url).search) return c.body(null, 400);
    setCookie(c, "agent_trust_viewer", data.subject, {
      path: "/trace-api",
      httpOnly: true,
      sameSite: "Strict",
      secure: !!config.demo,
      maxAge: 86400 * (config.demo ? 1 : 7),
    });
    return c.redirect(
      "/" + (data.task ?? "") + (data.event ? "?event=" + data.event : ""),
      303,
    );
  });
  app.get("/trace-api/*", async (c) => {
    const path = c.req.path.slice(11);
    const owner = getCookie(c, "agent_trust_viewer");
    if (path !== "agents" && (!owner || !/^[0-9a-f]{64}$/.test(owner)))
      return c.json({ reason: "VIEWER_REQUIRED" }, 401);
    return query(config, path, c.req.url, owner, send);
  });
  return app;
}
