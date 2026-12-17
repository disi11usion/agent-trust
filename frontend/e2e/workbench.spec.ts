import { test, expect } from "@playwright/test";
test("review a historical omitted quote and switch views", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("生成授权摘要")).toBeVisible();
  await page.screenshot({ path: "test-results/home.png" });
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeVisible();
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
  await page.screenshot({ path: "test-results/omitted.png" });
  await page.getByRole("button", { name: /遗漏的报价/ }).click();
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
  await page.getByText("执行模拟付款").click();
  await expect(page.getByText("已付款", { exact: true })).toBeVisible();
  await page.locator(".event-picker .select__trigger").click();
  await page.getByRole("option", { name: /下单申请/ }).click();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision strong")).toHaveText("ALLOW");
  await expect(page.getByRole("alert")).toHaveCount(0);
});

test.describe("touch interface", () => {
  test.use({
    hasTouch: true,
    isMobile: true,
    viewport: { width: 390, height: 844 },
  });
  test("mobile budget, source selection, drawer and payment revocation", async ({
    page,
  }) => {
    await page.goto("/");
    await expect(page.getByText("生成授权摘要")).toBeVisible();
    await page.screenshot({ path: "test-results/mobile.png", fullPage: true });
    const budget = page.getByRole("textbox", { name: /最高预算/ });
    await budget.fill("0");
    await expect(page.getByText("生成授权摘要")).toBeDisabled();
    await budget.fill("520");
    await page.getByText("两家商户").tap();
    await expect(
      page.getByText("比较两家商户，购买最低价的同款机械键盘，预算520元"),
    ).toBeVisible();
    await page.getByText("生成授权摘要").click();
    await page.getByText("确认授权并运行").click();
    await page.getByText("撤销授权").tap();
    await page.getByText("检验撤销拦截").click();
    await expect(page.locator(".decision strong")).toHaveText("DENY");
    await expect(page.getByText("REVOKED", { exact: true })).toBeVisible();
    await page.screenshot({
      path: "test-results/mobile-review.png",
      fullPage: true,
    });
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
      .toBeLessThanOrEqual(390);
    await page.locator(".react-flow__controls").scrollIntoViewIfNeeded();
    await expect(page.locator(".react-flow__controls")).toBeInViewport({
      ratio: 0.9,
    });
    await page.getByLabel("打开任务历史").tap();
    await page.getByRole("dialog").getByText("新建任务").click();
    await expect(page.getByText("生成授权摘要")).toBeVisible();
  });
});

test("keyboard confirmation, guide and history controls", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (err) => errors.push(err.message));
  page.on("console", (msg) => {
    if (msg.type() === "error") errors.push(msg.text());
  });
  await page.goto("/");
  await page.getByRole("button", { name: "演示指南" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await page.getByRole("button", { name: "收起任务栏" }).click();
  await expect(
    page.getByRole("complementary", { name: "任务导航" }),
  ).not.toBeVisible();
  await page.getByRole("button", { name: "展开任务栏" }).click();
  const input = page.getByRole("textbox", { name: /最高预算/ });
  await input.press("Enter");
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").press("Enter");
  await page.keyboard.press("ArrowDown");
  await page.keyboard.press("Enter");
  await page.getByRole("button", { name: "确认授权并运行" }).press("Enter");
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await page.getByRole("button", { name: "展开全部事件" }).click();
  await expect(page.locator(".react-flow__node")).toHaveCount(24);
  await expect(page.locator(".timeline")).not.toContainText("VERDICT");
  await expect(page.locator(".decision")).toContainText(
    "后续执行核对 · 已拦截",
  );
  await page.locator(".react-flow__node").first().press("Enter");
  await expect(page.locator(".event-detail h3")).toContainText("#1");
  expect(errors).toEqual([]);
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

test("meeting scheduling uses the same trace and gateway", async ({ page }) => {
  await page.goto("/");
  await page.getByText("会议排期").click();
  await page.locator(".scenario-picker .select__trigger").first().click();
  await page.getByRole("option", { name: "ann、bob、cai" }).click();
  await expect(page.getByText("为ann,bob,cai预约一个30分钟会议")).toBeVisible();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("预订会议")).toBeVisible();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "遗漏最后一位参会人的日程" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(
    page.getByText("DECISION_INPUT:cai", { exact: true }),
  ).toBeVisible();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await page.getByRole("button", { name: /遗漏的日程/ }).click();
  await expect(page.locator(".event-detail h3")).toContainText(
    "CalendarAgent-cai",
  );

  await page.getByRole("button", { name: /新建/ }).first().click();
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await expect(
    page.getByText(/已预订 · ann、bob、cai 12:00～12:30/),
  ).toBeVisible();
  await expect(page.locator(".decision strong")).toHaveText("ALLOW");
  await page.getByRole("button", { name: "开始", exact: true }).click();
  await expect(page.locator(".path-list")).toContainText("FREE_IN_ALL_INPUTS");
  await expect(page.locator(".task", { hasText: "已预订" })).toHaveCount(1);
  await expect(page.getByRole("alert")).toHaveCount(0);
});
