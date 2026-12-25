import type { Hono } from "hono";
import { resolve } from "node:path";

const immutable = "public, max-age=31536000, immutable";
const stable = new Set(["mark.svg", "fonts/figtree/latin.woff2"]);

// Only Vite-generated assets have content hashes. Never cache a missing file as a successful SPA route.
export function site(
  app: Hono<any>,

  root = resolve("dist"),
) {
  app.get("*", async (c) => {
    const path = c.req.path;
    if (
      path === "/api" ||
      path === "/trace-api" ||
      path.startsWith("/api/") ||
      path.startsWith("/trace-api/") ||
      path.startsWith("/run/")
    )
      return c.notFound();

    const local = path.slice(1);
    const hashed = /^assets\/[\w.-]+\.(?:css|js|woff2)$/.test(local);
    const resource = hashed || stable.has(local);
    const missing = () =>
      new Response(null, {
        status: 404,
        headers: { "Cache-Control": "no-cache" },
      });
    if (
      !resource &&
      local !== "index.html" &&
      (/^(assets|fonts)\//.test(local) || local.includes("."))
    )
      return missing();
    const file = Bun.file(resolve(root, resource ? local : "index.html"));
    if (!(await file.exists())) return missing();
    return new Response(file, {
      headers: { "Cache-Control": hashed ? immutable : "no-cache" },
    });
  });
}
