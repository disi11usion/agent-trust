import { test, expect, type Page } from "@playwright/test";
import { shot, fits } from "./pages";

async function enter(page: Page) {
  await page.goto("/app");
  await page.getByText(/演示设置/).click();
  await page.getByLabel("演示条件").selectOption({ label: "调高付款金额" });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".verdict")).toContainText("偏移");
  await page.getByText("查看全部证据").click();
  await expect(page.locator('[data-kind="EXEC_REQ"]')).toHaveCount(2);
  await page.locator('[data-kind="EXEC_REQ"] a').last().click();
}

test("locate signed drift and keep focus", async ({ page }) => {
  await enter(page);
  const url = page.url();
  const panel = page.locator(".drift-panel");
  await expect(panel.locator("> summary")).toContainText("首次可观察偏移 1 处");
  await panel.locator("> summary").press("Enter");
  await expect(panel).toContainText("未收到对应回执");
  await expect(panel.locator(".drift-values dd")).toHaveText([
    "486 元",
    "486 元",
    "489 元",
  ]);
  await expect(page.locator(".backward .first-drift")).toHaveCount(1);
  await shot(page, "drift-desktop");
  await panel.getByRole("button", { name: /调用登记/ }).click();
  await expect(page.locator("#trace-detail > b")).toContainText("登记调用");
  await panel.getByRole("button", { name: /定位首次偏移/ }).click();
  await expect(page.locator("#trace-detail > b")).toContainText("提出申请");
  await expect(page).toHaveURL(url);
  await panel.getByRole("link", { name: "查看字段依赖" }).click();
  await expect(page.locator(".field-canvas .first-drift")).toHaveCount(1);
  await expect(page.locator(".field-canvas .EXPECTED")).toHaveCount(1);
  await page.reload();
  await expect(panel.locator("> summary")).toContainText("结果偏移");
  await page.getByLabel("追溯字段", { exact: true }).selectOption("currency");
  await expect(page.locator(".drift-clean")).toBeVisible();
  await expect(panel).toHaveCount(0);
  await expect(page.locator(".field-canvas .first-drift")).toHaveCount(0);
  await page.goBack();
  await expect(panel).toBeVisible();
  await page.route("**/trace-report*", (r) =>
    r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
  );
  await page.getByText("重新核验").click();
  await expect(page.getByRole("alert")).toContainText("复验失败");
  await expect(panel).toHaveCount(0);
  await fits(page);
});
