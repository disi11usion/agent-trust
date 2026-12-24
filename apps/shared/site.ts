import type { Hono } from "hono";
import { resolve } from "node:path";

// Serve only built assets. Neither the source tree nor any credential path is addressable.
export function site(app: Hono<any>, base: "app" | "trace") {
  const root = resolve("dist");
  app.get("*", async (c) => {
    const path = c.req.path;
    if (
      path.startsWith("/api/") ||
      path.startsWith("/trace-api/") ||
      path.startsWith("/run/")
    )
      return c.notFound();
    const local = path.slice(base.length + 2);
    if (
      path.startsWith("/" + base + "/") &&
      /^(?:assets\/[\w.-]+\.(?:css|js|woff2)|fonts\/figtree\/latin.woff2|theme.js|mark.svg)$/.test(
        local,
      )
    ) {
      const file = Bun.file(resolve(root, local));
      return (await file.exists()) ? new Response(file) : c.notFound();
    }
    const home = Bun.file(resolve(root, "index.html"));
    return (await home.exists())
      ? new Response(home, { headers: { "Cache-Control": "no-store" } })
      : c.notFound();
  });
}
