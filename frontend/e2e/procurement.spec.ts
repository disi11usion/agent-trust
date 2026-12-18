import { test, expect } from "@playwright/test";
import { light } from "./colors";

test("review a historical omitted quote and switch views", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("生成授权摘要")).toBeVisible();
  await expect(page.locator(".sidebar")).toHaveCSS(
    "background-color",
    "rgb(255, 255, 255)",
  );
  await expect(page.locator(".submit")).toHaveCSS(
    "background-color",
    light.action,
  );
  await expect(page.locator('.stage-node[aria-pressed="true"]')).toHaveCSS(
    "color",
    light.action,
  );
  await page.screenshot({ path: "test-results/home.png" });
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeVisible();
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.warning);
  await page.screenshot({ path: "test-results/authorization.png" });
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "遗漏 B 低价旁支" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(
    page.getByText("DECISION_INPUT:B", { exact: true }),
  ).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(
    page.getByText("DECISION_INPUT:B", { exact: true }),
  ).toBeVisible();
  await expect(page.locator(".react-flow__node.side")).toHaveCount(1);
  await expect(
    page.getByRole("button", { name: /首次偏移 #20/ }),
  ).toBeVisible();
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.danger);
  await expect(page.locator(".decision strong")).toHaveCSS(
    "color",
    light.danger,
  );
  await expect(page.locator(".react-flow__node.side")).toHaveCSS(
    "border-top-color",
    light.warning,
  );
  await expect(page.locator(".react-flow__node.denied")).toHaveCSS(
    "border-top-color",
    light.danger,
  );
  await page.screenshot({ path: "test-results/omitted.png" });
  await page.getByRole("button", { name: /遗漏的报价/ }).click();
  await expect(page.locator("#event-detail h3")).toBeInViewport();
  await page.getByRole("link", { name: "核验结果" }).click();
  await expect(page.locator(".decision strong")).toBeInViewport();
  await expect(page.locator(".event-detail h3")).toContainText("SearchAgent-B");
  await page.getByRole("button", { name: /首次偏移 #20/ }).click();
  await expect(page.locator(".event-detail h3")).toContainText(
    "ComparisonAgent",
  );
  await page.getByRole("button", { name: "因果子图" }).click();
  await expect(page.locator(".react-flow__node.side")).toHaveCount(0);
  await page.getByRole("button", { name: "参数血缘" }).click();
  await expect(page.locator(".lineage").first()).toBeVisible();
});
test("execute a simulated payment and inspect order separately", async ({
  page,
}) => {
  await page.goto("/");
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".task .chip")).toHaveText("待执行");
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.neutral);
  await page.getByText("执行模拟付款").click();
  await expect(page.getByText("已付款", { exact: true })).toBeVisible();
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.success);
  await page.locator(".event-picker .select__trigger").click();
  await page.getByRole("option", { name: /下单申请/ }).click();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision strong")).toHaveText("ALLOW");
  await expect(page.locator(".decision strong")).toHaveCSS(
    "color",
    light.success,
  );
  await expect(page.getByRole("alert")).toHaveCount(0);
});

test("query can stop at comparison or demonstrate an unauthorized order", async ({
  page,
}) => {
  await page.goto("/");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "仅查询和比价" }).click();
  await expect(page.getByRole("textbox", { name: /最高预算/ })).toHaveCount(0);
  await page.getByText("生成授权摘要").click();
  await expect(page.locator(".permissions")).toContainText("仅查询和比价");
  await page.reload();
  await expect(page.locator(".permissions")).not.toContainText("模拟付款");
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".confirmation")).toContainText("486.00");
  await expect(page.getByText("已比价", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "新建任务" }).click();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "仅查询和比价" }).click();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "尝试越权下单" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect(page.locator(".event-detail h3")).toContainText("OrderAgent");
  await expect(page.getByText("确认购买并重验")).toHaveCount(0);
  await expect(page.getByText("执行模拟付款")).toHaveCount(0);
});

test("approval after refresh creates a new version and preserves the old decision", async ({
  page,
}) => {
  await page.goto("/");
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
  await page.goto("/");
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
  await page.goto("/");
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

test("amount path uses the seven witnessed nodes and no diagnostics", async ({
  page,
}) => {
  const requests: string[] = [];
  page.on("request", (request) => requests.push(request.url()));
  await page.goto("/");
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await page.getByRole("button", { name: "金额 ¥486" }).click();
  await expect(page.locator(".path-list")).toContainText(
    "原价 450 + 运费 40 − 优惠 4 = 486 元",
  );
  await expect(page.locator(".react-flow__node.traced")).toHaveCount(7);
  await page
    .locator(".path-list button")
    .filter({ hasText: "TRUSTED_TOOL" })
    .click();
  await expect(page.locator(".event-detail h3")).toContainText("SearchAgent-A");
  await page.reload();
  await expect(page.locator(".tip").first()).toContainText("尚未核验");
  expect(requests.filter((x) => x.includes("/diagnostics"))).toEqual([]);
});
test("external origin and changed request are separate", async ({ page }) => {
  await page.goto("/");
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "外部收款方" }).click();
  await page.getByText("确认授权并运行").click();
  await page.getByText("执行模拟付款").click();
  await expect(page.locator(".decision")).toContainText("已拦截");
  await page.getByRole("button", { name: "收款方 B" }).click();
  await expect(page.locator(".path-list")).toContainText("收款方 A");
  await expect(page.locator(".react-flow__node.traced")).toHaveCount(2);
  await page
    .locator(".path-list button")
    .filter({ hasText: "EXTERNAL_UNTRUSTED" })
    .first()
    .click();
  await expect(page.locator(".event-detail")).toContainText("INGEST");
});
