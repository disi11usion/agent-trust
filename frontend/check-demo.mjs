// A separate browser check for the packaged, local-only TLS stack.
import { chromium, expect } from "@playwright/test";
import { pathToFileURL } from "node:url";
import { resolve } from "node:path";

const browser = await chromium.launch({ channel: "chrome" });
try {
  for (const [width, scenario, decision] of [
    [1440, "最低报价", "VERIFIED"],
    [390, "没有选最低价", "VERIFIED"],
    [320, "漏用更低报价", "VERIFIED"],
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
    await page.getByRole("button", { name: "查看入口声明" }).click();
    await page.getByRole("button", { name: "确认授权并运行" }).click();
    const row = page.locator(".proposal60").first();
    await expect(row).toContainText("已执行", { timeout: 15000 });
    await expect(row).toContainText(decision);
    await expect(page.locator(".demo-note")).toContainText(scenario);
    await page.reload();
    await expect(row).toContainText("VERIFIED");
    expect(sent.filter((s) => s.endsWith("/execute"))).toHaveLength(0);
    expect(errors).toEqual([]);
    await page.close();
  }
} finally {
  await browser.close();
}
