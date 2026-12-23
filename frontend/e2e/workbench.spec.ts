import { test, expect } from "@playwright/test";

test.describe("touch interface", () => {
  test.use({
    hasTouch: true,
    isMobile: true,
    viewport: { width: 390, height: 844 },
  });
  test("mobile budget, source selection, drawer and payment revocation", async ({
    page,
  }) => {
    await page.goto("/workbench");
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
  await page.goto("/workbench");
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

test("the workflow preview follows draft inputs without running agents", async ({
  page,
}) => {
  const writes: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "POST" && r.url().includes("/api/"))
      writes.push(r.url());
  });
  await page.goto("/workbench");
  const preview = page.getByRole("region", { name: "调用链预览" });
  await expect(preview.locator(".parallel button")).toHaveCount(3);
  await page.getByText("两家商户").click();
  await expect(preview.locator(".parallel button")).toHaveCount(2);
  await preview.getByRole("button", { name: "商户 B" }).click();
  await expect(preview.locator(".preview-note")).toContainText("运费");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "仅查询和比价" }).click();
  await expect(preview.getByRole("button", { name: "平台核验" })).toHaveCount(
    0,
  );
  await page.getByText("会议排期").click();
  await expect(preview.getByRole("button", { name: "ann" })).toBeVisible();
  await expect(preview.getByRole("button", { name: "任务规划" })).toHaveCount(
    0,
  );
  await expect(preview.getByRole("button", { name: "平台核验" })).toBeVisible();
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
  await page.goto("/workbench");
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
  await page.goto("/workbench");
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

test("a different task's report cannot replace the selected evidence", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  const first = page.waitForResponse("**/reconstruct");
  await page.getByText("确认授权并运行").click();
  const previous = await (await first).json();
  await expect(page.locator(".confirmation")).toContainText("已预订");

  await page.locator(".new-task").click();
  await page.getByText("生成授权摘要").click();
  await page.route(
    "**/reconstruct",
    (route) => route.fulfill({ json: previous }),
    { times: 1 },
  );
  await page.getByText("确认授权并运行").click();
  await expect(page.getByRole("alert")).toContainText(
    "重建报告与当前任务或事件不匹配",
  );
  await expect(page.locator(".decision")).toHaveCount(0);
  await expect(page.locator(".task[aria-current] .chip")).toHaveText(
    "预订待核验",
  );
  await page.getByRole("button", { name: "刷新数据" }).click();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".confirmation")).toContainText("已预订");
});
