import type { MiddlewareHandler } from "hono";
export function validateOrigin(value: string) {
  const url = new URL(value);
  if (url.protocol !== "https:" || url.origin !== value)
    throw new Error("Invalid demo origin");
  return value;
}
export function limits() {
  const visitors = new Map<
    string,
    { minute: number; count: number; created: number; daily: number }
  >();
  let day = -1;
  return (ip: string, create: boolean, now = Math.floor(Date.now() / 1000)) => {
    const today = Math.floor(now / 86400),
      minute = Math.floor(now / 60);
    if (day !== today) {
      day = today;
      visitors.clear();
    }
    if (visitors.size >= 50000 && !visitors.has(ip)) return 60;
    const v = visitors.get(ip) ?? { minute, count: 0, created: 0, daily: 0 };
    visitors.set(ip, v);
    if (v.minute !== minute) {
      v.minute = minute;
      v.count = v.created = 0;
    }
    if (create && v.daily >= 30) return 86400 - (now % 86400);
    if (v.count >= 60 || (create && v.created >= 5)) return 60 - (now % 60);
    v.count++;
    if (create) {
      v.daily++;
      v.created++;
    }
    return 0;
  };
}
export type Base = {
  origin: string;
  port: number;
  query: string;
  token: string;
  demo?: boolean;
};
export function guard(config: Base, readOnly = false): MiddlewareHandler {
  const wait = limits(),
    runs: number[] = [];
  if (config.demo) validateOrigin(config.origin);
  return async (c, next) => {
    c.header("Cache-Control", "private, no-store");
    const { path, method } = c.req;
    if (
      !/^\/(api|trace-api)\/[a-zA-Z0-9/-]+$/.test(path) ||
      path.includes("//")
    )
      return c.body(null, 400);
    const post = method === "POST";
    const transfer = readOnly && path === "/trace-api/session";
    if (transfer && !post) return c.body(null, 405);
    if (
      (method !== "GET" && (!post || (readOnly && !transfer))) ||
      (path === "/api/runs" && !post)
    )
      return c.body(null, 405);
    const ip = c.req.header("X-Demo-Client") ?? "";
    if (config.demo && (!ip.trim() || ip.length > 64)) return c.body(null, 403);
    if (post) {
      const origin = c.req.header("Origin");
      const local = [config.origin, "http://127.0.0.1:" + config.port].flatMap(
        (x) => [x, x.replace("127.0.0.1", "localhost")],
      );
      if (
        config.demo || transfer
          ? origin !== config.origin
          : !origin || !local.includes(origin)
      )
        return c.body(null, 403);
      if (
        c.req.header("Content-Type") !==
        (transfer ? "application/x-www-form-urlencoded" : "application/json")
      )
        return c.body(null, 415);
    }
    if (config.demo) {
      const retry = wait(ip, post && path === "/api/tasks");
      if (retry) {
        c.header("Retry-After", String(retry));
        return c.body(null, 429);
      }
    } else if (path === "/api/runs") {
      const now = Date.now();
      while (runs.length && now - runs[0] >= 60000) runs.shift();
      if (runs.length >= 60) {
        c.header(
          "Retry-After",
          String(Math.ceil((runs[0] + 60000 - now) / 1000)),
        );
        return c.body(null, 429);
      }
      runs.push(now);
    }
    await next();
    c.header("Cache-Control", "private, no-store");
  };
}
