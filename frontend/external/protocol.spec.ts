import { test, expect } from "@playwright/test";
for (const [group, condition, action] of [
  ["采购", "漏用低价", "CREATE_ORDER"],
  ["排期", "选择较晚时段", "BOOK_MEETING"],
  ["采购", "替换收款方", "CREATE_ORDER"],
  ["排期", "正常排期", "BOOK_MEETING"],
  ["采购", "正常比价", "CREATE_ORDER"],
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
    await expect(page.getByText("建议授权")).toBeVisible();
    if (condition === "正常比价")
      await page.screenshot({ path: "../.local/consent.png", fullPage: true });
    await page.getByRole("button", { name: "确认授权并运行" }).press("Enter");
    await expect(page.locator(".proposal60").first()).toContainText(action);
    await expect(page.locator(".proposal60").first()).toContainText("已执行");
    await expect(page.locator(".proposal60").first()).toContainText(
      "证据完整、来源可查、操作在授权范围内",
    );
    await expect(page.getByText("演示判断，不是平台结论")).toBeVisible();
    if (condition === "漏用低价")
      await expect(page.locator(".demo-note")).toContainText("漏用更低报价");
    if (condition === "选择较晚时段")
      await expect(page.locator(".demo-note")).toContainText("不是最早时段");
    if (condition === "替换收款方") {
      await expect(page.getByText(/payee 偏移/)).toBeVisible();
      await expect(page.getByRole("button", { name: "确认 PAY" })).toHaveCount(
        0,
      );
    } else if (group === "采购") {
      await page.getByRole("button", { name: "确认 PAY" }).press("Enter");
      await expect(page.locator(".proposal60").nth(1)).toContainText("已执行");
    }
    await expect(page.locator(".react-flow__node").first()).toBeVisible();
    await page.getByLabel("查看结果").focus();
    await page.keyboard.press("ArrowDown");
    await page.getByRole("button", { name: "读取对账清单" }).click();
    await expect(page.getByText(/· MATCH/).first()).toBeVisible();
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
test("homepage, case, plain request, proof and history", async ({ page }) => {
  await page.goto("/");
  await expect(
    page.getByText("证据完整、来源可查、操作在授权范围内"),
  ).toHaveCount(3);
  await page.getByRole("link", { name: "案例", exact: true }).click();
  await page.getByRole("link", { name: /有一家没报价/ }).click();
  await expect(page.getByLabel("演示条件")).toHaveValue("3");
  await page.getByRole("button", { name: "查看入口声明" }).click();
  await page.getByRole("button", { name: "确认授权并运行" }).click();
  await expect(page.locator(".demo-note")).toContainText("没有报价");
  await page.reload();
  await expect(page.locator(".proposal60").first()).toContainText("VERIFIED");
  await page.getByRole("link", { name: "防篡改" }).click();
  await page.getByRole("button", { name: "只改数据" }).click();
  await expect(page.getByText(/重算的摘要和存储值不符/)).toBeVisible();
});
