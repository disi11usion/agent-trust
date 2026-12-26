// Check the actual signed verdict or historical receipt on the read-only JVM.
import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
const { port, task, event, cookies } = JSON.parse(readFileSync(0, "utf8"));
const baseURL = "http://127.0.0.1:" + port;
const browser = await chromium.launch({ channel: "chrome" });
try {
  const context = await browser.newContext({ baseURL });
  await context.addCookies(cookies.map((c) => ({ ...c, httpOnly: true })));
  const page = await context.newPage();
  const report = await (
    await page.request.get("/trace-api/events/" + event + "/trace-report")
  ).json();
  const historical = report.backwardTrace.focusEventType === "EXEC_RESULT";
  const gap = report.backwardTrace.gaps[0];
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto("/" + task + "?event=" + event);
    await expect(
      page.getByText(/主路径存在 1 处字段转交证据缺口/),
    ).toBeVisible();
    await expect(page.locator(".drift-panel summary").first()).toContainText(
      "有证据缺口，未定位到字段偏移",
    );
    await expect(page.locator("body")).not.toContainText(
      /主路径未发现证据缺口|证据完整|首次可观察偏移/,
    );
    if (historical) {
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await expect(page.getByText(/历史结论已通过签名核验/)).toBeVisible();
    } else
      await expect(page.locator(".trace-header")).toContainText(
        "转交记录不完整",
      );
    await page.getByRole("button", { name: /登记 .*缺少来自/ }).press("Enter");
    await expect(page.getByLabel("查看事件")).toHaveValue(gap.callEventId);
    if (width === 390) await page.keyboard.press("Escape");
    await page.getByRole("link", { name: /查看 .*value 的字段依赖/ }).click();
    await expect(page.locator("#field-info")).toContainText("来源无法确定");
    await expect(page.locator("#field-info")).toContainText("转交字段缺失");
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
  }
  console.log("Missing transfer and field links passed at 1440 and 390 px");
} finally {
  await browser.close();
}
