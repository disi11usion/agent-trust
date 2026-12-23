import { test, expect } from "@playwright/test";
import { light } from "./colors";

test("approval after refresh creates a new version and preserves the old decision", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: /合理就行/ }).click();
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision strong")).toHaveText("REQUIRE_APPROVAL");
  await expect(page.locator(".decision strong")).toHaveCSS(
    "color",
    light.warning,
  );
  await expect(page.locator(".confirmation")).toHaveCSS("color", light.warning);
  await page.screenshot({
    path: "test-results/approval.png",
    animations: "disabled",
  });
  await expect(page.getByText("执行模拟付款")).toHaveCount(0);
  await page.reload();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".confirmation")).toContainText("CNY 486.00");
  await page.getByText("确认购买并重验").click();
  await expect(page.locator(".event-picker")).toContainText("v2 付款申请");
  await page.getByText("执行模拟付款").click();
  await expect(page.getByText("已付款", { exact: true })).toBeVisible();
  await page.locator(".event-picker .select__trigger").click();
  await page.getByRole("option", { name: /v1 下单申请/ }).click();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision strong")).toHaveText("REQUIRE_APPROVAL");
  await expect(page.locator(".decision")).toContainText("已失效");
  await expect(page.locator(".timeline")).not.toContainText("EXEC_RESULT");
  await expect(page.getByText("确认购买并重验")).toHaveCount(0);
});

test("a lower quote after approval cannot reuse the confirmation", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: /合理就行/ }).click();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "确认后 B 降价" }).click();
  await page.getByText("确认授权并运行").click();
  await page.getByText("确认购买并重验").click();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect(page.locator(".decision")).toContainText(
    "APPROVED_PARAMETERS_CHANGED",
  );
  await expect(page.getByText("执行模拟付款")).toHaveCount(0);
});

test("narrow screen can withdraw a pending approval", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/workbench");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: /合理就行/ }).click();
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.getByText("确认购买并重验")).toBeEnabled();
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBeLessThanOrEqual(390);
  await page.getByText("撤销授权").click();
  await expect(page.locator(".decision")).toContainText("已失效");
  await expect(page.locator(".timeline")).not.toContainText("EXEC_RESULT");
  await expect(page.getByText("确认购买并重验")).toHaveCount(0);
  await expect(page.getByText("执行模拟付款")).toHaveCount(0);
});
