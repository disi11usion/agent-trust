import { test, expect } from "@playwright/test";

const light = {
  action: "rgb(25, 89, 209)",
  success: "rgb(8, 115, 66)",
  warning: "rgb(128, 86, 0)",
  danger: "rgb(186, 37, 52)",
  neutral: "rgb(82, 101, 128)",
};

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
  await expect(page.locator(".path-list")).toBeInViewport();
  await expect(page.locator(".path-list")).toContainText("FREE_IN_ALL_INPUTS");
  await expect(
    page.locator(".path-list button").filter({ hasText: "TRUSTED_TOOL" }),
  ).toHaveCount(3);
  await page
    .locator(".path-list button")
    .filter({ hasText: "CalendarAgent-bob · TRUSTED_TOOL" })
    .click();
  await expect(page.locator(".event-detail")).toContainText("INGEST");
  await expect(page.locator(".task", { hasText: "已预订" })).toHaveCount(1);
  await expect(page.getByRole("alert")).toHaveCount(0);
});

test("failure trace has signed calendar inputs and no booking", async ({
  page,
}) => {
  await page.goto("/");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page
    .getByRole("option", { name: "无共同空闲时段" })
    .click({ timeout: 4000 });
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision")).toContainText("NO_COMMON_SLOT");
  await expect(page.locator(".decision")).toContainText("未提出执行申请");
  await expect(page.locator(".event-detail h3")).toContainText(
    "SchedulerAgent",
  );
  await expect(page.locator(".timeline")).toContainText("INGEST");
  await expect(page.locator(".timeline")).not.toContainText("EXEC_REQ");
  await page.reload();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision")).toContainText("NO_COMMON_SLOT");
});

test("a raw booking result is never a verified booking", async ({ page }) => {
  await page.goto("/");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await page.route("**/reconstruct", async (route) => {
    const response = await route.fetch();
    const data = await response.json();
    data.execution = {
      ...data.execution,
      status: "UNKNOWN",
      gaps: ["UNPAIRED_BOOKING"],
      resource: null,
    };
    await route.fulfill({ response, json: data });
  });
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision")).toContainText("UNPAIRED_BOOKING");
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.neutral);
  await expect(page.getByText(/已预订/)).toHaveCount(0);
  await page.reload();
  await expect(page.locator(".tip").first()).toContainText("尚未核验");
  await expect(page.getByText(/已预订/)).toHaveCount(0);
});

test("the workflow preview follows draft inputs without running agents", async ({
  page,
}) => {
  const writes: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "POST" && r.url().includes("/api/"))
      writes.push(r.url());
  });
  await page.goto("/");
  const preview = page.getByRole("region", { name: "调用链预览" });
  await expect(preview.locator(".parallel button")).toHaveCount(3);
  await page.getByText("两家商户").click();
  await expect(preview.locator(".parallel button")).toHaveCount(2);
  await preview.getByRole("button", { name: "商户 B" }).click();
  await expect(preview.locator(".preview-note")).toContainText("运费");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "仅查询和比价" }).click();
  await expect(preview.getByRole("button", { name: "执行网关" })).toHaveCount(
    0,
  );
  await page.getByText("会议排期").click();
  await expect(preview.getByRole("button", { name: "ann" })).toBeVisible();
  await expect(preview.getByRole("button", { name: "任务规划" })).toHaveCount(
    0,
  );
  await expect(preview.getByRole("button", { name: "执行网关" })).toBeVisible();
  await expect(page.getByRole("radio", { name: /会议排期/ })).toBeChecked();
  await page.screenshot({
    path: "test-results/meeting.png",
    animations: "disabled",
  });
  expect(writes).toEqual([]);
});

test("narrow screens keep the full draft and preview accessible", async ({
  page,
}) => {
  await page.goto("/");
  for (const width of [1280, 1024, 768, 390, 320]) {
    await page.setViewportSize({ width, height: 800 });
    await expect(page.locator(".setup-form")).toBeVisible();
    const overflow = await page
      .locator(".setup, .setup-card, .preview-panel, .setup-form")
      .evaluateAll((nodes) =>
        nodes
          .filter((n) => n.scrollWidth > n.clientWidth + 1)
          .map((n) => n.className),
      );
    expect(overflow, "overflow at " + width).toEqual([]);
  }
});

test("task history can be searched and a pending scope reopened", async ({
  page,
}) => {
  await page.goto("/");
  for (const amount of ["411", "422", "433", "444"]) {
    await page.getByRole("textbox", { name: /最高预算/ }).fill(amount);
    await page.getByText("生成授权摘要").click();
    await expect(page.getByText("确认授权并运行")).toBeEnabled();
    await page.getByRole("button", { name: "新建任务" }).click();
  }
  await page.getByRole("textbox", { name: "搜索任务" }).fill("422元");
  await expect(page.locator(".task")).toHaveCount(1);
  await page.locator(".task").click();
  await expect(page.locator(".request-preview")).toContainText("422元");
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
});

test("graphite theme follows the workbench across reload and preserves the selected evidence", async ({
  page,
}) => {
  await page.goto("/");
  const dark = page.getByRole("button", { name: "切换至石墨主题" });
  await dark.focus();
  await dark.press("Enter");
  await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
  await page.reload();
  await expect(
    page.getByRole("button", { name: "切换至浅色主题" }),
  ).toBeVisible();
  await expect(page.getByText("生成授权摘要")).toBeEnabled();
  await page.screenshot({
    path: "test-results/console.png",
    animations: "disabled",
  });
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "遗漏 B 低价旁支" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect(page.locator(".react-flow__node.side")).toHaveCount(1);
  await expect(page.locator(".react-flow__node.denied")).toHaveCount(1);
  const heading = await page.locator(".event-detail h3").innerText();
  const edge = page.locator(".react-flow__edge-path").first();
  const ink = () => edge.evaluate((e) => getComputedStyle(e).stroke);
  const graphite = await ink();
  const normalNode = page
    .locator(".react-flow__node:not(.side):not(.denied)")
    .first();
  const surface = () =>
    normalNode.evaluate((e) => getComputedStyle(e).backgroundColor);
  const graphiteSurface = await page
    .locator(".topbar")
    .evaluate((e) => getComputedStyle(e).backgroundColor);
  await expect.poll(surface).toBe(graphiteSurface);
  const controlInk = await page
    .locator(".react-flow__controls-button")
    .first()
    .evaluate((e) => getComputedStyle(e).color);
  expect(controlInk).toBe(
    await page.locator(".topbar").evaluate((e) => getComputedStyle(e).color),
  );
  await page.screenshot({
    path: "test-results/console-trace.png",
    animations: "disabled",
  });
  await page.getByRole("button", { name: "切换至浅色主题" }).click();
  await expect(page.locator(".event-detail h3")).toHaveText(heading);
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect.poll(ink).not.toBe(graphite);
  await expect.poll(surface).not.toBe(graphiteSurface);
  await expect(page.locator(".new-task")).toHaveCSS(
    "background-color",
    light.action,
  );
  await expect(page.locator(".decision strong")).toHaveCSS(
    "color",
    light.danger,
  );
  await page.reload();
  await expect(dark).toBeVisible();
});
test("theme switching works on a phone with browser storage disabled", async ({
  page,
}) => {
  await page.addInitScript(() =>
    Object.defineProperty(window, "localStorage", {
      get() {
        throw new DOMException("Denied", "SecurityError");
      },
    }),
  );
  await page.setViewportSize({ width: 320, height: 760 });
  await page.goto("/");
  await page.getByRole("button", { name: "切换至石墨主题" }).click();
  await expect(page.getByText("生成授权摘要")).toBeEnabled();
  await expect(
    page.getByRole("button", { name: "切换至浅色主题" }),
  ).toBeVisible();
  await page.getByText("会议排期").click();
  await page.getByRole("button", { name: "打开任务历史" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).not.toBeVisible();
  expect(
    await page
      .locator(".topbar")
      .evaluate((e) => e.scrollWidth <= e.clientWidth),
  ).toBe(true);
  await page.screenshot({
    path: "test-results/console-mobile.png",
    fullPage: true,
    animations: "disabled",
  });
});
