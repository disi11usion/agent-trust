import { expect, test, type Page } from "@playwright/test";

// Real services end to end. Only the integrity and receipt tests alter a response.
const conclusion = (page: Page) =>
  page.getByRole("region", { name: "任务结论" });

async function start(page: Page, scenario?: string, meeting = false) {
  await page.goto("/workbench/new");
  if (meeting) await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await expect(page).toHaveURL(/\/workbench\/[0-9a-f-]{36}$/);
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  if (scenario) {
    await page.locator(".scenario-picker .select__trigger").click();
    await page.getByRole("option", { name: scenario, exact: true }).click();
  }
  await page.getByText("确认授权并运行").click();
}

async function fits(page: Page) {
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth - window.innerWidth,
    ),
  ).toBeLessThanOrEqual(0);
}

for (const [width, dark] of [
  [1440, false],
  [390, true],
] as const)
  test(`order and separately confirmed payment at ${width}px`, async ({
    page,
  }) => {
    const errors: string[] = [];
    page.on("pageerror", (e) => errors.push(e.message));
    await page.setViewportSize({ width, height: 900 });
    await page.goto("/");
    await page.getByRole("link", { name: "工作台" }).click();
    await expect(page).toHaveURL(/\/workbench$/);
    if (dark)
      await page.getByRole("button", { name: "切换至石墨主题" }).click();
    await start(page);
    await expect(conclusion(page)).toContainText("已下单，等你确认付款");
    await expect(conclusion(page)).toContainText("商户 A，486.00 元");
    await fits(page);
    await page.screenshot({ path: `test-results/ordered-${width}.png` });
    const pay = page.getByRole("button", { name: "确认模拟付款" });
    await pay.press("Enter");
    await expect(conclusion(page)).toContainText("已下单并付款");
    await expect(pay).toHaveCount(0);
    await page.getByRole("button", { name: "重建调用链" }).click();
    await expect(page.locator(".decision strong").first()).toHaveText("已执行");
    await expect(page.locator(".decision")).not.toContainText("无法核实");
    await fits(page);
    await page.screenshot({
      path: `test-results/paid-${width}.png`,
      fullPage: true,
    });
    await page.reload();
    await expect(conclusion(page)).toContainText("已下单并付款");
    expect(errors).toEqual([]);
  });

for (const [scenario, title, detail, code] of [
  ["错选较贵报价", "已拦截，没有下单", "高于已取得报价", "NOT_LOWEST"],
  ["遗漏 B 低价旁支", "已拦截，没有下单", "遗漏", "OMITTED_QUOTE"],
  ["缺少 B 报价", "已拦截，没有下单", "商户 B", "MISSING_QUOTE:B"],
  [
    "外部收款方",
    "已下单，付款申请未通过",
    "订单的商户是 A，付款申请的收款方却是 B",
    "UNVERIFIED_payee",
  ],
  ["付款涨价", "已下单，付款申请未通过", "金额", "MISMATCH_amountMinor"],
] as const)
  test(`${scenario} explains the refusal`, async ({ page }) => {
    await start(page, scenario);
    await expect(conclusion(page)).toContainText(title);
    await expect(conclusion(page)).toContainText(detail);
    await expect(conclusion(page)).toContainText(code);
    await expect(
      page.getByRole("button", { name: "确认模拟付款" }),
    ).toHaveCount(0);
    const deviation = conclusion(page).getByRole("button", {
      name: /首次偏移/,
    });
    if (code !== "MISSING_QUOTE:B") {
      await deviation.click();
      await expect(page.locator("#event-detail h3")).toBeInViewport();
    }
    await page.getByRole("button", { name: "重建调用链" }).click();
    await expect(page.locator(".decision")).toContainText("DENY");
    await expect(page.locator(".decision")).not.toContainText(
      "预期 B → 实际 B",
    );
    await page.screenshot({ path: `test-results/${code.split(":")[0]}.png` });
  });

test("a meeting is booked by the calendar and a missing slot is explained", async ({
  page,
}) => {
  await start(page, undefined, true);
  await expect(conclusion(page)).toContainText("会议已预订");
  await expect(conclusion(page)).toContainText("ann、bob");
  const booked = page.url();
  await start(page, "无共同空闲时段", true);
  await expect(conclusion(page)).toContainText("运行没有完成");
  await expect(conclusion(page)).toContainText("没有共同的空闲时段");
  await page.goBack();
  await page.goto(booked);
  await expect(conclusion(page)).toContainText("会议已预订");
});

test("addresses restore a task, support back and reject an unknown task", async ({
  page,
}) => {
  await start(page);
  await expect(conclusion(page)).toContainText("已下单");
  const first = page.url();
  await page.locator(".new-task").click();
  await expect(page).toHaveURL(/\/workbench\/new$/);
  await page.goBack();
  await expect(page).toHaveURL(first);
  await expect(conclusion(page)).toContainText("已下单");
  await page.goto("/workbench/00000000-0000-4000-8000-000000000000");
  await expect(page.getByRole("alert")).toContainText("找不到这个任务");
  await expect(conclusion(page)).toHaveCount(0);
});

test("untrusted evidence and a missing receipt are never shown as success", async ({
  page,
}) => {
  await start(page);
  await expect(conclusion(page)).toContainText("已下单，等你确认付款");
  let change: (graph: any) => void = (graph) => {
    graph.run.executions[0].state = "AWAITING_RECEIPT";
    graph.run.possiblyExecuted = true;
  };
  await page.route("**/graph", async (route) => {
    const response = await route.fetch();
    const json = await response.json();
    change(json);
    await route.fulfill({ response, json });
  });
  await page.reload();
  await expect(conclusion(page)).toContainText("可能已执行，等待回执");
  // The platform may be unable to derive any run from a damaged chain.
  change = (graph) => {
    graph.integrity = { trusted: false, unverifiedSegments: ["SIGNATURE:29"] };
    delete graph.run;
  };
  await page.reload();
  await expect(conclusion(page)).toContainText("证据不可信");
  await expect(conclusion(page)).toContainText("SIGNATURE:29");
  await expect(page.getByRole("button", { name: /模拟付款/ })).toHaveCount(0);
  await page.screenshot({ path: "test-results/untrusted.png" });
});
