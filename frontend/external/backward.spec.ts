import { expect, test, type Page } from "@playwright/test";
import { fits, shot } from "./pages";

async function purchase(page: Page, condition = "正常比价") {
  await page.goto("/workbench");
  await page.getByLabel("演示条件").selectOption({ label: condition });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await page.getByRole("button", { name: "确认付款" }).click();
  await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
  await expect(page.getByText("正在接收上报…")).toHaveCount(0);
}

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
  await payment.press("Enter");
  await expect(panel.getByText(/查看引用回执/)).toBeVisible();
  await expect(panel.locator(".digest")).toHaveText(digest!);
  await panel.getByText(/查看引用回执/).click();
  await expect(panel.getByText(/查看签名结论/)).toBeVisible();
  await basis.filter({ hasText: "接单" }).click();
  await expect(panel.locator(".digest")).not.toHaveText(digest!);
  await panel.getByText(/查看引用回执/).click();
  await expect(page.locator("#trace-detail > b")).toContainText("接单");
  await page
    .locator(".backward .react-flow__node")
    .filter({ hasText: "比价" })
    .press("Enter");
  const detail = page.locator("#trace-detail");
  await expect(detail).toContainText("已选中");
  await detail.getByText("原始事件与摘要").click();
  await expect(detail.locator("pre").first()).toContainText("eventHash");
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
  await page.getByLabel("事件编号").fill(id);
  await page.getByText("按事件追溯").click();
  await expect(page).toHaveURL(/workbench\?event=/);
  await expect(start).toHaveValue(id);
  await page.route("**/trace-report", (r) =>
    r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
  );
  await page.getByText("重新核验").click();
  await expect(page.getByRole("alert")).toContainText("复验失败");
  await expect(page.locator(".backward")).toHaveCount(0);
});

test("mobile graphite separates the unused branch from the order", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await purchase(page, "漏用低价");
  await page.getByRole("button", { name: "切换至石墨主题" }).click();
  await page.locator('[data-kind="EXEC_RESULT"] a').first().click();
  const graph = page.locator(".backward");
  await expect(graph).not.toContainText("询价 B");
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
  await page
    .locator(".binding")
    .getByText(/查看引用回执/)
    .click();
  await expect(page.locator(".binding")).toContainText("执行依据已核验");
  await graph.locator(".branch").filter({ hasText: "询价 B" }).click();
  await expect(page.locator("#trace-detail")).toContainText("证据详情 · 旁支");
  await fits(page);
  await page.getByRole("button", { name: /旁支证据/ }).click();
  await expect(graph.locator(".branch")).toHaveCount(0);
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
  await page.goto(url.replace(/workbench\/[^?]+/, "workbench/" + bad));
  await expect(page.getByRole("alert")).toContainText("不匹配");
  for (const id of ["unknown", bad]) {
    await page.getByLabel("事件编号").fill(id);
    await page.getByText("按事件追溯").click();
    await expect(page.getByRole("alert")).toContainText(
      id === bad ? "找不到事件" : "无效",
    );
    await expect(page.locator(".backward")).toHaveCount(0);
  }
  const visitor = await browser.newPage();
  await visitor.goto(new URL("/workbench", url).href);
  await visitor.getByText("查看入口声明").click();
  await expect(visitor.getByText("确认授权并运行")).toBeVisible();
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

test("a denied verdict has no receipt link or execution basis", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.getByLabel("演示条件").selectOption({ label: "越权下单" });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await page.locator('[data-kind="VERDICT"] a').click();
  await expect(page.locator(".binding")).toContainText(
    "目前未收到引用该结论的执行回执",
  );
  await expect(page.locator(".binding")).not.toContainText("执行依据已核验");
  await expect(page.locator(".backward .basis")).toHaveCount(0);
  await expect(page.locator("#trace-detail")).toContainText(
    "已查询，未收到回执",
  );
});
