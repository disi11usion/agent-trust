import { expect, test, type Page } from "@playwright/test";

// The explanatory pages against real services. Only the last two tests alter a response.
async function run(page: Page, key: string) {
  await page.goto("/cases/" + key);
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await expect(page).toHaveURL(/\/workbench\/[0-9a-f-]{36}$/);
  await expect(page.locator(".proposal60").first()).toContainText("VERIFIED");
}
async function fits(page: Page) {
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth - window.innerWidth,
    ),
  ).toBeLessThanOrEqual(0);
}
async function shot(page: Page, name: string) {
  await fits(page);
  await page.screenshot({ path: `test-results/${name}.png`, fullPage: true });
}

for (const [width, dark] of [
  [1280, false],
  [1280, true],
  [375, false],
] as const) {
  const suffix = `${width}-${dark ? "dark" : "light"}`;
  test.describe(suffix, () => {
    const errors: string[] = [];
    test.beforeEach(async ({ page }) => {
      errors.length = 0;
      page.on("pageerror", (e) => errors.push(e.message));
      await page.setViewportSize({ width, height: 860 });
      if (dark)
        await page.addInitScript(() =>
          localStorage.setItem("agenttrust.theme", "dark"),
        );
    });
    test.afterEach(() => expect(errors).toEqual([]));

    test("home leads to a case and every page is reachable", async ({
      page,
    }) => {
      await page.goto("/");
      await page.getByRole("button", { name: "三家都比过了" }).click();
      await expect(page.getByText("只看申请无法确定")).toBeVisible();
      await page.getByRole("button", { name: "看三种经过" }).press("Enter");
      await expect(
        page.getByRole("heading", { name: "同一份申请，三种经过" }),
      ).toBeFocused();
      await page.getByRole("button", { name: "对账" }).click();
      await expect(page.getByText("商户签名的清单")).toBeVisible();
      await shot(page, "home-" + suffix);
      await page.getByRole("link", { name: "案例", exact: true }).click();
      await expect(page.getByRole("heading", { level: 1 })).toBeFocused();
      await expect(page).toHaveTitle(/四个案例/);
      await shot(page, "list-" + suffix);
      await page.getByRole("link", { name: /漏用一份报价/ }).click();
      await expect(
        page.getByRole("button", { name: "查看入口声明" }),
      ).toBeEnabled();
      await shot(page, "consent-" + suffix);
      await page.goBack();
      await page.getByRole("link", { name: "工作台" }).click();
      await expect(page).toHaveURL(/\/workbench$/);
      await fits(page);
    });

    test("tampering is caught with and without new hashes", async ({
      page,
    }) => {
      await page.goto("/proof");
      const result = page.locator(".notice");
      await expect(result).toContainText("摘要和签名都通过");
      await page.getByRole("button", { name: "只改数据" }).click();
      await expect(result).toContainText("从记录 3 起，重算的摘要和存储值不符");
      await page.getByRole("button", { name: /重算后续摘要/ }).click();
      await expect(result).toContainText("从记录 3 起验签失败");
      await shot(page, "proof-" + suffix);
      await page.getByRole("button", { name: "恢复原样" }).click();
      await page.getByLabel("记录 1 的内容").fill("你同意：最多 900 元");
      await expect(result).toContainText("从记录 1 起");
    });

    test("an omitted quote is replayed, checked and traced", async ({
      page,
    }) => {
      await run(page, "omit");
      await expect(page.locator(".demo-note")).toContainText("漏用更低报价");
      await expect(page.locator(".side-node")).toContainText("SearchAgent-B");
      await page.getByRole("button", { name: "读取对账清单" }).click();
      await expect(page.getByText(/· MATCH/)).toHaveCount(4);
      await shot(page, "evidence-" + suffix);
      await page.reload();
      await expect(page.locator(".proposal60").first()).toContainText("已执行");
    });
  });
}
test.describe("without motion", () => {
  test.use({ reducedMotion: "reduce" });
  test("a trusted purchase is paid only after confirmation", async ({
    page,
  }) => {
    await run(page, "normal");
    await expect(page.locator(".proposal60").nth(1)).toContainText(
      "CONFIRMATION_REQUIRED",
    );
    await page.getByText("确认 PAY").click();
    await expect(page.locator(".proposal60").nth(1)).toContainText("已执行");
  });
  test("a missing quote and changed payee remain distinct", async ({
    page,
  }) => {
    await run(page, "missing");
    await expect(page.locator(".demo-note")).toContainText("没有报价");
    await run(page, "payee");
    await expect(page.locator(".proposal60").nth(1)).toContainText(
      "PARAMETER_DRIFT",
    );
  });
  test("home examples submit the same order", async ({ page }) => {
    const orders = [];
    for (const key of ["normal", "missing", "omit"]) {
      await run(page, key);
      const view = await (
        await page.request.get(
          "/api/tasks/" + page.url().split("/").at(-1) + "/intent-view",
        )
      ).json();
      orders.push(view.proposals[0].content);
    }
    expect(orders[0]).toEqual(orders[1]);
    expect(orders[0]).toEqual(orders[2]);
  });
  test("untrusted evidence never retains an old decision", async ({ page }) => {
    await run(page, "normal");
    await page.route("**/intent-view", (r) =>
      r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
    );
    await page.getByText("重新核验").click();
    await expect(page.getByRole("alert")).toContainText("复验失败");
    await expect(page.locator(".proposal60")).toHaveCount(0);
  });
  test("unknown tasks and missing inventories are reported", async ({
    page,
  }) => {
    await run(page, "normal");
    await page.route("**/reconciliation", (r) => r.fulfill({ status: 503 }));
    await page.getByText("读取对账清单").click();
    await expect(page.getByText("对账服务不可用")).toBeVisible();
    await page.goto("/workbench/00000000-0000-4000-8000-000000000001");
    await expect(page.getByRole("alert")).toContainText("找不到任务");
  });
});
