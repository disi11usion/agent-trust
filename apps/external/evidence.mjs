import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
const { port, task, event, cookies } = JSON.parse(readFileSync(0, "utf8"));
const browser = await chromium.launch({ channel: "chrome" });
try {
  const context = await browser.newContext();
  await context.addCookies(cookies.map((c) => ({ ...c, httpOnly: true })));
  const page = await context.newPage();
  page.setDefaultTimeout(6000);
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto(
      "http://127.0.0.1:" + port + "/" + task + "?event=" + event,
    );
    if (width === 390)
      await page.getByRole("button", { name: "证据详情", exact: true }).click();
    const panel = page.locator("#trace-detail");
    for (const [name, content] of [
      ["完整性与执行资格", "授权已经撤销"],
      ["委派链", "剩余 0 级"],
      ["输入证据", "多方佐证"],
      ["判定依据", "历史重算"],
    ]) {
      const summary = panel
        .locator("summary")
        .filter({ hasText: name })
        .first();
      await summary.press("Enter");
      const fold = summary.locator("..");
      await expect(fold).toContainText(content);
      expect(
        await fold.evaluate((el) => el.scrollWidth - el.clientWidth),
      ).toBeLessThanOrEqual(2);
    }
    await panel
      .locator("details")
      .filter({ hasText: "当时的证据" })
      .first()
      .getByRole("button")
      .first()
      .press("Enter");
    await expect(panel.getByRole("button", { name: /返回起点/ })).toBeVisible();
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
  }
  console.log(
    "Evidence panels, event navigation and keyboard passed at 1440 and 390 px",
  );
} finally {
  await browser.close();
}
