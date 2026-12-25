import { html } from "hono/html";
import type { Context } from "hono";
import { target } from "../shared/navigation";
import { subject } from "./sign";

export function handoff(c: Context, origin: string, token?: string) {
  const to = target(new URL(c.req.url).searchParams);
  if (!to) return c.body(null, 400);
  if (!token)
    return c.html(
      '<meta charset="utf-8"><p>请从业务端打开。<a href="/">返回业务端</a></p>',
      401,
    );
  c.header("Referrer-Policy", "strict-origin");
  c.header(
    "Content-Security-Policy",
    "default-src 'none'; script-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action " +
      origin,
  );
  return c.html(
    html`<!doctype html>
      <html lang="zh-CN">
        <meta charset="utf-8" /><title>打开追溯台</title>
        <form method="post" action="${origin}/trace-api/session">
          <input type="hidden" name="subject" value="${subject(token)}" />
          ${Object.entries(to).map(([name, value]) => html`<input type="hidden" name="${name}" value="${value}" />`)}
          <button>打开追溯台</button>
        </form>
        <script src="/api/transfer"></script>
      </html>`,
  );
}
