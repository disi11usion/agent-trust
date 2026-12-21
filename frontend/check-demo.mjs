// A separate browser check for the packaged, local-only TLS stack.
import { chromium, expect } from "@playwright/test";
import { pathToFileURL } from "node:url";
import { resolve } from "node:path";

const browser = await chromium.launch({ channel: "chrome" });
try {
  for (const [width, scenario, decision] of [
    [1440, "正常比价", "ALLOW"],
    [390, "错选较贵报价", "DENY"],
    [320, "遗漏 B 低价旁支", "DENY"],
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
    await expect(page.locator(".privacy")).toContainText("24 小时");
    if (width === 390)
      await page.getByRole("button", { name: "切换至石墨主题" }).click();
    expect(sent).toHaveLength(0);
    await page.getByText("生成授权摘要").click();
    await expect(
      page.locator(".scenario-picker .select__trigger"),
    ).toContainText(scenario);
    await page.getByText("确认授权并运行").click();
    if (decision === "ALLOW") {
      // The latest request is the pending payment. Inspect the completed order instead.
      await expect(page.locator(".decision strong")).toHaveText("尚未执行");
      await page.locator(".event-picker .select__trigger").click();
      await page.getByRole("option", { name: /下单申请/ }).click();
      await page.getByRole("button", { name: "重建调用链" }).click();
    }
    await expect(page.locator(".decision strong")).toHaveText(decision);
    await page.reload();
    await expect(
      page.getByRole("button", { name: "重建调用链" }),
    ).toBeVisible();
    expect(sent.filter((s) => s.endsWith("/execute"))).toHaveLength(0);
    expect(errors).toEqual([]);
    console.log("PASS", width, scenario, decision);
    await page.close();
  }
} finally {
  await browser.close();
}
