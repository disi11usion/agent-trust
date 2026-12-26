import { choose, purchase } from "./pages";
import { expect, test } from "@playwright/test";
import { fits, shot } from "./pages";

test("follow a signed receipt through the workbench and reopen its link", async ({
  page,
  context,
}) => {
  await purchase(page);
  const receipts = page.locator('[data-kind="EXEC_RESULT"] a');
  const request = page.locator('[data-kind="EXEC_REQ"] a').first();
  const first = new URL(
    (await request.getAttribute("href"))!,
    page.url(),
  ).searchParams.get("event")!;
  await request.press("Enter");
  const start = page.getByRole("combobox", { name: "追溯起点" });
  await expect(start).toHaveValue(first);
  await expect(page.locator(".origin")).toContainText("下单申请");
  await expect(page.locator(".backward")).not.toContainText("收款");
  await page.getByText("返回完整任务").click();
  await receipts.last().click();
  const paid = page.url();
  const id = new URL(paid).searchParams.get("event")!;
  await expect(start).toHaveValue(id);
  await expect(page.locator(".origin")).toContainText("收款");
  await page.getByRole("button", { name: "展开 2 步" }).click();
  await page.getByRole("button", { name: "展开 3 步" }).click();
  await expect(page.locator(".backward")).toContainText("再次确认");
  await expect(page.locator(".backward .react-flow__node.chosen")).toHaveCount(
    1,
  );
  await expect(page.locator(".demo-note")).toHaveCount(0);
  const basis = page.locator(".backward .react-flow__node.basis");
  await expect(basis).toHaveCount(2);
  await expect(page.locator(".react-flow__edge.basis")).toHaveCount(2);
  const panel = page.locator(".binding");
  await expect(panel).toContainText("执行依据已核验");
  const payment = basis.filter({ hasText: "收款" });
  await panel.getByText("结论摘要与标识").click();
  await expect(panel.locator(".digest")).toHaveText(/^[a-f0-9]{64}$/);
  const digest = await panel.locator(".digest").textContent();
  await shot(page, "trace-light");
  const viewport = page.locator(".backward .react-flow__viewport");
  const original = await viewport.elementHandle();
  const paymentId = (await payment.getAttribute("data-id"))!;
  await payment.press("Enter");
  await expect(start).toHaveValue(paymentId);
  await expect(payment).toHaveClass(/origin/);
  await expect(payment).toHaveClass(/current/);
  expect(await original!.evaluate((el) => el.isConnected)).toBe(true);
  await expect(panel.getByText(/查看引用回执/)).toBeVisible();
  await expect(panel.locator(".digest")).toHaveText(digest!);
  await page.getByText(/回到关键执行点/).click();
  await expect(panel.getByText(/查看签名结论/)).toBeVisible();
  await basis.filter({ hasText: "接单" }).click();
  await expect(panel.locator(".digest")).not.toHaveText(digest!);
  await panel.getByText(/查看引用回执/).click();
  await expect(page.locator("#trace-detail .event-title > div")).toContainText(
    "接单",
  );
  const comparison = page
    .locator(".backward .react-flow__node")
    .filter({ hasText: "比价" });
  // React Flow reconciles its node store after the detail panel commits.
  await expect(
    page.locator(".backward .react-flow__node.current"),
  ).toContainText("接单");
  await expect(comparison).toBeVisible();
  await comparison.focus();
  await expect(comparison).toBeFocused();
  const comparisonId = (await comparison.getAttribute("data-id"))!;
  await comparison.press("Enter");
  await expect(start).toHaveValue(comparisonId);
  expect(await original!.evaluate((el) => el.isConnected)).toBe(true);
  const detail = page.locator("#trace-detail");
  await expect(detail).toContainText("已选中");
  await detail.getByText("原始事件与摘要").click();
  await expect(detail.locator("pre").first()).toContainText("eventHash");
  await detail.getByText("相关证据与调用关系").click();
  await detail
    .getByRole("button", { name: /登记调用/ })
    .last()
    .click();
  await expect(detail).toContainText("已转交");
  await page.getByRole("button", { name: /辅助证据/ }).click();
  await expect(
    page.getByRole("button", { name: /查询追溯结论.*收款/ }),
  ).toHaveCount(0);
  await page.locator(".choice").filter({ hasText: "确认收到" }).first().click();
  await expect(detail).toContainText("证据详情 · 辅助");
  await page.getByText(/回到关键执行点/).click();
  await start.selectOption(first);
  await expect(page.locator(".origin")).toContainText("下单申请");
  await page.goBack();
  await expect(start).toHaveValue(id);
  await page.goForward();
  await expect(start).toHaveValue(first);
  await page.goBack();
  await expect(start).toHaveValue(id);
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.getByText("复制追溯链接").click();
  await expect(page.getByText("已复制")).toBeVisible();
  const url = await page.evaluate(() => navigator.clipboard.readText());
  expect(url).toEqual(paid);
  const tab = await context.newPage();
  await tab.goto(url);
  await expect(tab.locator(".origin")).toContainText("收款");
  await tab.close();
  await page.reload();
  await expect(start).toHaveValue(id);
  await page.getByRole("button", { name: "任务历史" }).click();
  await page.getByLabel("事件编号").fill(id);
  await page.getByText("按事件追溯").click();
  await expect(page).toHaveURL(/\/\?event=/);
  await expect(start).toHaveValue(id);
  await page.route("**/trace-report", (r) =>
    r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
  );
  await page.getByRole("button", { name: "重新核验" }).click();
  await expect(page.getByRole("alert")).toContainText("复验失败");
  await expect(page.locator(".backward")).toHaveCount(0);
});

test("mobile separates the unused branch from the order", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await purchase(page, "漏用低价");

  await page.locator('[data-kind="EXEC_RESULT"] a').first().click();
  const graph = page.locator(".backward");
  await expect(graph.locator(".unused")).toContainText("未引用");
  await page.getByRole("button", { name: /旁支证据/ }).press("Enter");
  await expect(
    graph.locator(".branch").filter({ hasText: "询价 B" }),
  ).toBeVisible();
  await expect(
    graph.locator(".branch.receipt").filter({ hasText: "收款" }),
  ).toBeVisible();
  await expect(graph.locator(".origin")).toContainText("接单");
  await expect(
    graph.locator(".react-flow__node.basis:not(.branch)"),
  ).toHaveCount(1);
  await shot(page, "trace-mobile");
  await graph.locator(".react-flow__node.basis:not(.branch)").press("Enter");
  await expect(graph.locator(".origin")).toContainText("执行依据");
  await page.getByRole("button", { name: "证据详情", exact: true }).click();
  await page
    .locator(".binding")
    .getByText(/查看引用回执/)
    .click();
  await expect(page.locator(".binding")).toContainText("执行依据已核验");
  await page.keyboard.press("Escape");
  await page.getByText(/回到关键执行点/).click();
  await graph.locator(".branch").filter({ hasText: "询价 B" }).click();
  await expect(graph.locator(".origin")).toContainText("询价 B");
  await expect(page.locator("#trace-detail .event-title > div")).toContainText(
    "询价 B",
  );
  await page.getByText(/回到关键执行点/).click();
  await fits(page);
  await expect(page.getByRole("button", { name: /旁支证据/ })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.getByRole("button", { name: /旁支证据/ }).click();
  await expect(graph.locator(".branch:not(.unused)")).toHaveCount(0);
});

test("reject a mismatched task, invalid event and another owner", async ({
  page,
  browser,
}) => {
  await purchase(page);
  await page.locator('[data-kind="VERDICT"] a').last().click();
  await expect(page.locator(".origin")).toContainText("执行依据");
  await expect(page.locator(".backward .receipt")).toHaveCount(1);
  await expect(page.locator(".binding")).toContainText("查看引用回执");
  const url = page.url();
  const bad = "00000000-0000-4000-8000-000000000001";
  await page.goto(url.replace(new URL(url).pathname, "/" + bad));
  await expect(page.getByRole("alert")).toContainText("不匹配");
  for (const id of ["unknown", bad]) {
    await page.getByRole("button", { name: "任务历史" }).click();
    await page.getByLabel("事件编号").fill(id);
    await page.getByText("按事件追溯").click();
    await expect(page.getByRole("alert")).toContainText(
      id === bad ? "找不到事件" : "无效",
    );
    await expect(page.locator(".backward")).toHaveCount(0);
  }
  const visitor = await browser.newPage();
  await visitor.goto(url);
  await expect(visitor.getByRole("alert")).toContainText("请从业务端打开");
  await choose(visitor);
  await expect(visitor.getByText("确认授权并运行")).toBeVisible();
  await visitor.goto("/api/handoff");
  await visitor.waitForURL(
    "**:" + (Number(process.env.STACK_UI_PORT) + 1) + "/",
  );
  await visitor.goto(url);
  await expect(visitor.getByRole("alert")).toContainText("找不到事件");
  await expect(visitor.locator(".backward")).toHaveCount(0);
  await visitor.close();
});

test("a late response cannot displace a newly verified focus", async ({
  page,
}) => {
  await purchase(page);
  const receipt = page.locator('[data-kind="EXEC_RESULT"] a').last();
  const payment = new URL(
    (await receipt.getAttribute("href"))!,
    page.url(),
  ).searchParams.get("event")!;
  const gate = Promise.withResolvers<void>();
  const waiting = Promise.withResolvers<void>();
  const done = Promise.withResolvers<void>();
  await page.route(
    "**/trace-report",
    async (route) => {
      const response = await route.fetch();
      waiting.resolve();
      await gate.promise;
      await route.fulfill({ response });
      done.resolve();
    },
    { times: 1 },
  );
  await page.locator('[data-kind="EXEC_REQ"] a').first().click();
  await waiting.promise;
  await page.getByRole("button", { name: "任务历史" }).click();
  await page.getByLabel("事件编号").fill(payment);
  await page.getByText("按事件追溯").click();
  await expect(page.locator(".origin")).toContainText("收款");
  gate.resolve();
  await done.promise;
  await page.getByRole("button", { name: /定位起点/ }).click();
  await expect(page.locator(".origin")).toBeFocused();
  await expect(page.locator(".origin")).toContainText("收款");
  await page.getByRole("button", { name: "适配画布" }).click();
  await expect(page.getByRole("combobox", { name: "追溯起点" })).toHaveValue(
    payment,
  );
});
