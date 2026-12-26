import { choose } from "./pages";
import { test, expect, type Page } from "@playwright/test";
import { shot, fits } from "./pages";

async function task(page: Page, group = "采购", condition = "正常比价") {
  await choose(page, group === "排期", condition);
  await page.getByText("确认授权并运行").click();
  if (condition === "正常比价") {
    await page.getByRole("button", { name: "确认付款" }).click();
    await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
  }
  await page.getByText("查看全部证据").click();
  await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
  await expect(page.locator("#trace-detail")).toBeVisible();
}

test("follow the amount through self fields and witness", async ({
  page,
  context,
}) => {
  await task(page);
  const focus = page.url();
  const detail = page.locator("#trace-detail");
  await expect(detail.locator('[data-field="payee"]')).toContainText(
    "调用方提供",
  );
  await expect(detail.locator('[data-field="amountMinor"]')).toContainText(
    "智能体计算声明",
  );
  await expect(detail.locator('[data-field="currency"]')).toContainText(
    "签名回执见证",
  );
  await page.getByText(/^字段来源 ·/).click();
  await page
    .locator('[data-field="amountMinor"]')
    .getByText("追溯字段")
    .press("Enter");
  const canvas = page.locator(".field-canvas"),
    info = page.locator("#field-info");
  await expect(canvas.locator(".react-flow__node")).toHaveCount(12);
  await expect(canvas.locator(".react-flow__edge")).toHaveCount(11);
  await expect(canvas.locator(".WITNESS")).toHaveCount(3);
  await canvas.locator(".computed").press("Enter");
  await expect(info).toContainText("平台未核验业务计算公式");
  await expect(info.locator(".input-link")).toHaveCount(3);
  await expect(info).toContainText("self.priceMinor");
  await page.evaluate(() => window.scrollTo(0, 0));
  await shot(page, "dag-desktop");
  await info
    .locator(".input-link")
    .filter({ hasText: "self.priceMinor" })
    .getByRole("button")
    .click();
  await expect(info).toContainText("与签名回执一致");
  await info.locator(".input-link button").press("Enter");
  await expect(info.locator("h2").first()).toContainText("工具签名回执");
  await expect(info).toContainText("Merchant");
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.getByText("复制追溯链接").click();
  await expect(page.getByText("已复制")).toBeVisible();
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  await page.reload();
  await expect(page).toHaveURL(copied);
  await expect(info.locator("h2").first()).toContainText("工具签名回执");
  await page.getByLabel("追溯字段", { exact: true }).selectOption("payee");
  await expect(canvas.locator(".PARAMETER")).toHaveCount(1);
  await expect(canvas.locator(".WITNESS")).toHaveCount(0);
  await page.getByText("查看起点执行依据").click();
  await expect(page.locator("#trace-detail .event-title > div")).toContainText(
    "查询追溯结论",
  );
  await page.goBack();
  await page.getByText("返回事件追溯").click();
  await expect(page).toHaveURL(focus);
  await expect(page.locator(".binding")).toContainText("执行依据已核验");
  await page
    .locator(".backward .computed,.backward .react-flow__node")
    .filter({ hasText: "比价" })
    .first()
    .click();
  await expect(page.locator("#trace-detail .event-title > div")).toContainText(
    "比价",
  );
  await page.getByText(/^字段来源 ·/).click();
  await page
    .locator('[data-field="amountMinor"]')
    .getByText("追溯字段")
    .click();
  await expect(canvas.locator(".SELECTED_FROM")).toHaveCount(1);
  const params = new URL(page.url()).searchParams;
  expect(params.get("event")).toBe(params.get("fieldEvent"));
  expect(params.get("event")).not.toBe(
    new URL(focus).searchParams.get("event"),
  );
  await fits(page);
});

test("calendar gathers every reported lookup and parameter", async ({
  page,
}) => {
  await task(page, "排期", "正常排期");
  await page.getByLabel("沿字段追溯").selectOption("start");
  const path = page.locator(".field-path");
  await expect(path).toContainText("开始从哪里来");
  await expect(path).toContainText("签名调用参数");
  await expect(path).toContainText("平台未核验计算公式");
  await page.getByLabel("沿字段追溯").selectOption("");
  await page.getByText(/^字段来源 ·/).click();
  await page.locator('[data-field="start"]').getByText("追溯字段").click();
  await expect(page.locator(".field-canvas .PARAMETER")).toHaveCount(3);
  await expect(page.locator(".field-canvas .generated")).toHaveCount(3);
  await page.locator(".field-canvas .computed").click();
  await expect(page.locator("#field-info .input-link")).toHaveCount(6);
  await page.evaluate(() => window.scrollTo(0, 0));
  await shot(page, "dag-calendar");
});
