import { test, expect } from "@playwright/test";
for (const [group, condition, action] of [
  ["采购", "漏用低价", "下单"],
  ["排期", "选择较晚时段", "预订会议"],
  ["采购", "替换收款方", "下单"],
  ["排期", "正常排期", "预订会议"],
  ["采购", "正常比价", "下单"],
]) {
  test(group + condition, async ({ page }) => {
    const mobile = condition === "正常排期";
    if (mobile) await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/workbench");
    if (condition === "选择较晚时段" || condition === "替换收款方")
      await page.getByRole("button", { name: "切换至石墨主题" }).click();
    await page.getByLabel("演示场景").selectOption({ label: group });
    await page.getByLabel("演示条件").selectOption({ label: condition });
    await page.getByRole("button", { name: "查看入口声明" }).focus();
    await page.keyboard.press("Enter");
    await expect(
      page.getByRole("heading", { name: "核对声明与授权" }),
    ).toBeVisible();
    await expect(
      page.getByRole("heading", { name: "你要授权的事" }),
    ).toBeVisible();
    if (condition === "正常比价")
      await page.screenshot({ path: "../.local/consent.png", fullPage: true });
    await page.getByRole("button", { name: "确认授权并运行" }).press("Enter");
    await expect(page.locator(".proposal60").first()).toContainText(action);
    await expect(page.locator(".proposal60").first()).toContainText("已执行");
    await expect(page.locator(".proposal60").first()).toContainText(
      "证据完整、来源可查、操作在授权范围内",
    );
    await expect(
      page.getByRole("heading", { name: "调用链追溯结论" }),
    ).toBeVisible();
    if (condition === "漏用低价")
      await expect(page.locator(".demo-note")).toContainText(
        "漏用了更低的报价",
      );
    if (condition === "选择较晚时段")
      await expect(page.locator(".demo-note")).toContainText("不是最早时段");
    if (condition === "替换收款方") {
      await expect(
        page.getByText("收款方在付款这一步从 A 变成了 B"),
      ).toBeVisible();
      await expect(page.getByRole("button", { name: "确认付款" })).toHaveCount(
        0,
      );
    } else if (group === "采购") {
      await page.getByRole("button", { name: "确认付款" }).press("Enter");
      await expect(page.locator(".proposal60").nth(1)).toContainText("已执行");
    }
    await expect(page.locator(".react-flow__node").first()).toBeVisible();
    await page.getByLabel("查看结果").focus();
    await page.keyboard.press("ArrowDown");
    await page.getByRole("button", { name: "显示原始字段" }).click();
    await expect(page.locator(".proposal60").first()).toContainText("VERIFIED");
    await page.getByRole("button", { name: "只看中文" }).click();
    await expect(page.getByText("VERIFIED", { exact: true })).toHaveCount(0);
    await page.getByRole("button", { name: "读取对账清单" }).click();
    await expect(page.getByText(/签名的回执/).first()).toBeVisible();
    await expect
      .poll(() => page.evaluate(() => document.body.scrollWidth <= innerWidth))
      .toBe(true);
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({
      path: "../.local/" + condition + ".png",
      fullPage: true,
      animations: "disabled",
    });
  });
}
test("plain requests, history and revocation", async ({ page }) => {
  await page.goto("/#wrong");
  await expect(page).toHaveURL(/\/workbench#wrong$/);
  await expect(page.getByLabel("演示条件")).toHaveValue("1");
  await page.getByRole("button", { name: "查看入口声明" }).click();
  await page.getByRole("button", { name: "确认授权并运行" }).click();
  await expect(page.locator(".demo-note")).toContainText("没有选最低价");
  await expect(page.locator(".library a[aria-current]")).toHaveCount(1);
  await page.reload();
  await expect(page.locator(".proposal60").first()).toContainText("可信");
  await page.getByText(/完整事件/).click();
  await page.getByText("#1 你 保存原话").click();
  await expect(page.locator("pre").first()).toContainText("eventHash");
  await page.getByRole("button", { name: "撤销授权" }).click();
  await expect(page.getByText("授权已撤销")).toBeVisible();
  await expect(page.getByRole("button", { name: "确认付款" })).toHaveCount(0);
});
