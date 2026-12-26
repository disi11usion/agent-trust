// A separate browser check for the packaged, local-only TLS stack.
import { chromium, expect } from "@playwright/test";
import { pathToFileURL } from "node:url";
import { resolve } from "node:path";

const browser = await chromium.launch({ channel: "chrome" });
try {
  for (const [width, scenario, decision] of [
    [1440, "选的就是最低价", "可信"],
    [390, "没有选最低价", "可信"],
    [320, "漏用了更低的报价", "可信"],
  ]) {
    const page = await browser.newPage({
      ignoreHTTPSErrors: true,
      viewport: { width, height: 900 },
    });
    const errors = [];
    page.on("pageerror", (e) => errors.push(e.message));
    page.on("console", (m) => {
      if (m.type() === "error") errors.push(m.text());
    });
    const sent = [];
    page.on("request", (r) => {
      if (r.method() === "POST") sent.push(new URL(r.url()).pathname);
    });
    const file = pathToFileURL(
      resolve("../deploy/release/site/index.html"),
    ).href;
    await page.goto(file);
    const index = [1440, 390, 320].indexOf(width);
    const link = page.getByRole("link").nth(index);
    expect(await link.getAttribute("href")).toMatch(
      /^https:\/\/localhost:8443\/#(standard|wrong|omission)$/,
    );
    await link.focus();
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
    await page.screenshot({
      path: `test-results/intro-${width}.png`,
      fullPage: true,
    });
    await link.press("Enter");
    await page.getByRole("button", { name: "核对需求" }).click();
    await page.getByRole("button", { name: "确认授权并运行" }).click();
    const row = page.locator(".proposal60").first();
    await expect(row).toContainText("执行方已签名报告执行", { timeout: 15000 });
    await expect(row).toContainText(decision);
    await expect(page.locator(".demo-note")).toContainText(scenario);
    await page.getByRole("button", { name: "确认付款" }).click();
    const receipt = page.locator(".receipt-row a").last();
    await expect(page.locator(".receipt-row")).toHaveCount(2);
    const popup = page.waitForEvent("popup");
    await receipt.click();
    const trace = await popup;
    await expect(trace.locator(".binding")).toContainText("执行依据已核验");
    const businessHost = new URL(page.url()).hostname;
    const traceHost = new URL(trace.url()).hostname;
    expect(traceHost).toBe("trace.localhost");
    expect(businessHost).toBe("localhost");
    const context = page.context();
    const owners = await context.cookies();
    expect(owners.map((c) => c.name).sort()).toEqual([
      "agent_trust_owner",
      "agent_trust_viewer",
    ]);
    for (const cookie of owners) {
      const viewer = cookie.name === "agent_trust_viewer";
      expect(cookie.domain).toBe(viewer ? traceHost : businessHost);
      expect(cookie.path).toBe(viewer ? "/trace-api" : "/api");
      expect(
        cookie.httpOnly && cookie.secure && cookie.sameSite === "Strict",
      ).toBe(true);
      expect(trace.url().includes(cookie.value)).toBe(false);
    }
    for (const [site, foreign] of [
      [trace, "/api/tasks"],
      [page, "/trace-api/tasks"],
    ]) {
      const url = new URL(foreign, site.url()).href;
      expect((await context.cookies(url)).length).toBe(0);
      expect((await site.request.get(url)).status()).toBe(404);
    }
    await trace.close();
    await page.reload();
    await expect(row).toContainText("可信");
    expect(sent.filter((s) => s.endsWith("/execute"))).toHaveLength(0);
    expect(errors).toEqual([]);
    await page.close();
  }
} finally {
  await browser.close();
}
