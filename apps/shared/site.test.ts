import { expect, test } from "bun:test";
import { Hono } from "hono";
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { site } from "./site";
import { guard } from "./guard";

for (const base of ["app", "trace"] as const) {
  test(
    base + " only caches existing versioned assets for one year",
    async () => {
      const root = mkdtempSync(join(tmpdir(), "agenttrust-site-"));
      try {
        const app = new Hono();
        const api = base === "app" ? "/api" : "/trace-api";
        app.use(
          api + "/*",
          guard(
            { origin: "http://localhost", port: 8080, query: "", token: "" },
            base === "trace",
          ),
        );
        app.get(api + "/tasks", (c) => c.json([]));
        site(app, root);
        expect(
          (
            await app.request(
              base === "app" ? "/trace-api/tasks" : "/api/tasks",
            )
          ).status,
        ).toBe(404);
        const stable = ["mark.svg", "fonts/figtree/latin.woff2"];
        const assets = [
          "assets/main-abc123.js",
          "assets/main-def456.css",
          "assets/body-abc123.woff2",
        ];
        mkdirSync(join(root, "assets"));
        mkdirSync(join(root, "fonts/figtree"), { recursive: true });
        for (const path of ["index.html", ...stable, ...assets])
          writeFileSync(join(root, path), path);
        async function check(
          path: string,
          status: number,
          cache: string,
          body?: string,
        ) {
          const res = await app.request(path);
          expect(res.status).toBe(status);
          expect(res.headers.get("cache-control")).toBe(cache);
          if (body) expect(await res.text()).toBe(body);
        }
        for (const file of assets)
          await check(
            "/" + file,
            200,
            "public, max-age=31536000, immutable",
            file,
          );
        for (const file of stable)
          await check("/" + file, 200, "no-cache", file);
        for (const route of [
          "/" + base,
          "/" + base + "/task?event=example",
          "/index.html",
        ])
          await check(route, 200, "no-cache", "index.html");
        for (const missing of [
          "assets/missing.js",
          "assets/missing.css",
          "assets/not-found.png",
          "fonts/missing.woff2",
          "missing.svg",
        ])
          await check("/" + missing, 404, "no-cache");
        await check(api + "/tasks", 200, "private, no-store", "[]");
      } finally {
        rmSync(root, { recursive: true, force: true });
      }
    },
  );
}
