import { expect, test, type Page } from "@playwright/test";

// The explanatory pages against real services. Only the last two tests alter a response.
const tab = (page: Page, name: string) => page.getByRole("tab", { name });
const conclusion = (page: Page) => page.getByRole("region", { name: "结论" });

async function run(page: Page, key: string) {
  await page.goto("/cases/" + key);
  await page.getByRole("button", { name: "授权并运行" }).click();
  await expect(page).toHaveURL(new RegExp(`/cases/${key}/[0-9a-f-]{36}$`));
  await expect(tab(page, "证据全不全")).toBeEnabled();
  await expect(page.getByRole("button", { name: "重放" })).toBeVisible();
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
        page.getByRole("button", { name: "授权并运行" }),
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
      const log = page.getByRole("list", { name: "经过" });
      await expect(log).toContainText("B 家到手价 459 元");
      await expect(log).toContainText("用了 A、C 的报价，选了 A 家 486 元");
      await expect(log).toContainText("没有接单");
      await shot(page, "story-" + suffix);
      const node = page.getByRole("button", { name: "询价 B，459 元" });
      await node.press("Enter");
      await expect(log.locator("[aria-current]")).toContainText("459");
      await expect(page.locator(".record")).toContainText("SearchAgent-B");
      await tab(page, "证据全不全").click();
      await expect(page.locator(".calls .good")).toHaveCount(6);
      await expect(page.getByText("OMITTED_QUOTE")).toBeVisible();
      await expect(page.getByText("DECISION_INPUT:B")).toBeVisible();
      await expect(page.getByLabel("商户对账")).toContainText(
        "核对了 3 条记录，全部一致",
      );
      await shot(page, "evidence-" + suffix);
      await page.getByRole("button", { name: "结论可不可信" }).click();
      await expect(conclusion(page)).toContainText("证据不全，结论不可信");
      await expect(conclusion(page)).toContainText(/首次偏移 #\d+/);
      await expect(page.getByLabel("谁做了决定")).toContainText("没有接单");
      await expect(page.getByLabel("字段来源")).toContainText("450 元");
      await shot(page, "trust-" + suffix);
      await page.reload();
      await expect(page.getByRole("button", { name: "重放" })).toBeVisible();
    });
  });
}

// Reduced motion shows every step at once, so the remaining tests need not wait for playback.
test.describe("without motion", () => {
  test.use({ contextOptions: { reducedMotion: "reduce" } });

  test("a trusted purchase is paid only after a second confirmation", async ({
    page,
  }) => {
    await run(page, "normal");
    const log = page.getByRole("list", { name: "经过" });
    await expect(log).toContainText("用了 A、B、C 的报价");
    await expect(log).not.toContainText("确认付款");
    await page.getByRole("button", { name: "确认模拟付款" }).click();
    await expect(log).toContainText("再次查询结论后收款");
    await expect(page.getByRole("button", { name: "重放" })).toBeVisible();
    await expect(
      page.getByRole("button", { name: "确认模拟付款" }),
    ).toHaveCount(0);
    await page.screenshot({ path: "test-results/paid.png", fullPage: true });
    await tab(page, "证据全不全").click();
    await expect(page.getByText("平台没有发现缺口")).toBeVisible();
    await expect(page.getByLabel("商户对账")).toContainText(
      "5 条记录，全部一致",
    );
    await tab(page, "结论可不可信").click();
    await expect(conclusion(page)).toContainText("证据完整，结论可信");
    await expect(page.getByLabel("谁做了决定")).toContainText("已收款");
    await page.getByRole("link", { name: "在工作台看完整证据图" }).click();
    await expect(page.getByRole("region", { name: "任务结论" })).toContainText(
      "已下单并付款",
    );
  });

  test("a missing quote and a swapped payee keep separate causes", async ({
    page,
  }) => {
    await run(page, "missing");
    await expect(page.getByRole("list", { name: "经过" })).toContainText(
      "B 家没有给出报价",
    );
    await tab(page, "证据全不全").click();
    await expect(page.locator(".calls")).toContainText("失败");
    await expect(page.getByText("没有取得 B 家的报价")).toBeVisible();
    await tab(page, "结论可不可信").click();
    await expect(conclusion(page)).toContainText("MISSING_QUOTE:B");

    await run(page, "payee");
    await tab(page, "结论可不可信").click();
    await expect(conclusion(page)).toContainText("来源不对，付款不可信");
    await expect(page.getByLabel("字段来源")).toContainText("外部文字");
    await expect(page.getByLabel("谁做了决定")).toContainText("已接单");
    await expect(page.getByLabel("谁做了决定")).toContainText("没有发生");
    await page.screenshot({ path: "test-results/payee.png", fullPage: true });
  });

  test("the three cases on the home page submit the same request", async ({
    page,
  }) => {
    const requests: string[] = [];
    for (const key of ["normal", "missing", "omit"]) {
      await run(page, key);
      const id = page.url().split("/").at(-1);
      const graph = await page.evaluate(
        (path) => fetch(path).then((r) => r.json()),
        `/api/tasks/${id}/graph`,
      );
      const { output } = graph.events.find(
        (e: any) => e.eventType === "EXEC_REQ" && e.action === "CREATE_ORDER",
      );
      requests.push(JSON.stringify(Object.entries(output).sort()));
    }
    expect(new Set(requests).size).toBe(1);
    expect(requests[0]).toContain("48600");
  });

  test("untrusted evidence never keeps the wording of a case", async ({
    page,
  }) => {
    await run(page, "normal");
    await page.route("**/graph", async (route) => {
      const response = await route.fetch();
      const json = await response.json();
      json.integrity = { trusted: false, unverifiedSegments: ["SIGNATURE:29"] };
      await route.fulfill({ response, json });
    });
    await page.reload();
    await expect(
      page.getByRole("button", { name: "确认模拟付款" }),
    ).toHaveCount(0);
    await tab(page, "结论可不可信").click();
    await expect(conclusion(page)).toContainText("证据不可信");
    await expect(conclusion(page)).not.toContainText("结论可信");
    await expect(page.getByLabel("谁做了决定")).toContainText("没有结论");
  });

  test("an unknown task and an unreachable ledger are reported", async ({
    page,
  }) => {
    await page.goto("/cases/omit/00000000-0000-4000-8000-000000000000");
    await expect(page.getByRole("alert")).toBeVisible();
    await run(page, "omit");
    await page.route("**/reconciliation", (route) =>
      route.fulfill({ status: 503, body: "" }),
    );
    await tab(page, "证据全不全").click();
    await expect(page.getByRole("alert")).toContainText("暂时读不到商户账本");
    await page.unroute("**/reconciliation");
    await page.getByRole("button", { name: "重新对账" }).click();
    await expect(page.getByLabel("商户对账")).toContainText("全部一致");
  });
});
