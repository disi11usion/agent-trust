// The Python harness stops the real JVM only after both pages show the authenticated receipt.
import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
const { port, task, event, cookies } = JSON.parse(readFileSync(0, "utf8"));
const browser = await chromium.launch({ channel: "chrome" });
try {
  const context = await browser.newContext({
    baseURL: "http://127.0.0.1:" + port,
  });
  await context.addCookies(cookies.map((c) => ({ ...c, httpOnly: true })));
  const business = await context.newPage(),
    trace = await context.newPage();
  await business.goto("/" + task);
  await trace.goto(
    "http://127.0.0.1:" + (port + 1) + "/" + task + "?event=" + event,
  );
  const receipts = business.locator('[data-kind="EXEC_RESULT"]');
  await expect(receipts).toHaveCount(2);
  await expect(trace.locator(".binding")).toContainText("执行依据已核验");
  console.log("READY");
  for (const [page, button] of [
    [business, "刷新结果"],
    [trace, "重新核验"],
  ]) {
    await page.bringToFront();
    await expect(async () => {
      const message = page.getByRole("alert").first();
      if (!(await message.isVisible()))
        await page
          .getByRole("button", { name: button, exact: true })
          .first()
          .click({ timeout: 1500 });
      await expect(message).toContainText("不可用", { timeout: 2000 });
    }).toPass({ timeout: 15000 });
  }
  await expect(receipts).toHaveCount(0);
  await expect(business.locator(".verdict")).toHaveCount(0);
  await expect(trace.locator(".binding")).toHaveCount(0);
  await expect(trace.locator(".backward")).toHaveCount(0);
} finally {
  await browser.close();
}
