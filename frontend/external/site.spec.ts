import { expect, test } from "@playwright/test";
import { fits, run, shot, step } from "./pages";

// The explanatory pages against real services.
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

    test("home leads to every page", async ({ page }) => {
      await page.goto("/");
      await page.getByRole("button", { name: "三家都比过了" }).click();
      await expect(page.getByText("只看申请无法确定")).toBeVisible();
      await page.getByRole("button", { name: "看三种经过" }).press("Enter");
      await expect(
        page.getByRole("heading", { name: "同一份申请，三种经过" }),
      ).toBeFocused();
      await shot(page, "home-" + suffix);
      const nav = page.getByRole("navigation", { name: "页面" });
      for (const [name, title] of [
        ["案例", "五个案例，两个领域"],
        ["追溯规则", "改改条件，看追溯结论怎么变"],
        ["智能体", "每个智能体，先说清自己"],
        ["防篡改", "篡改一条记录试试"],
        ["工作台", "新建任务"],
      ]) {
        const link = nav.getByRole("link", { name, exact: true });
        await link.click();
        await expect(page.getByRole("heading", { level: 1 })).toHaveText(title);
        await expect(page.getByRole("heading", { level: 1 })).toBeFocused();
        await expect(page).toHaveTitle(title + " · AgentTrust");
        await expect(link).toBeInViewport({ ratio: 0.95 });
        await shot(page, `${name}-${suffix}`);
      }
    });

    test("conditions change the trace conclusion, prices do not", async ({
      page,
    }) => {
      await page.goto("/rules");
      const verdict = page.locator(".verdict");
      const press = (name: string) =>
        page.getByRole("button", { name, exact: true }).press("Enter");
      await expect(verdict).toContainText("VERIFIED");
      await press("拿到了，没用");
      await expect(verdict).toContainText("VERIFIED");
      await expect(page.locator(".demo-note")).toContainText("漏用");
      await press("把收款方换成 X");
      await expect(verdict).toContainText("PARAMETER_DRIFT");
      await press("已撤销");
      await expect(verdict).toContainText("REVOKED");
      await press("恢复初始条件");
      await press("没有上报");
      await expect(verdict).toContainText("证据不完整");
      await expect(
        page.getByRole("button", { name: "B 家 459" }),
      ).toBeDisabled();
      await fits(page);
    });

    test("agent contracts come from the registry", async ({ page }) => {
      await page.goto("/agents");
      const list = page.locator(".identities button");
      await expect(list).toHaveCount(13);
      // Also in view when the page is opened directly on a phone.
      await expect(
        page.getByRole("link", { name: "智能体", exact: true }),
      ).toBeInViewport({ ratio: 0.95 });
      await page.getByRole("button", { name: /SearchAgent-A/ }).click();
      await expect(page.getByText("自己算出来的")).toBeVisible();
      await expect(page.getByText("商户回执的商品原价")).toBeVisible();
      await page.getByRole("button", { name: "改一处再上报" }).click();
      await expect(page.getByText("CONTRACT_NOT_APPROVED")).toBeVisible();
      await shot(page, "contract-" + suffix);
      await page.getByRole("button", { name: "改回来" }).click();
      await expect(page.getByText("CONTRACT_NOT_APPROVED")).toHaveCount(0);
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
      await page.getByRole("button", { name: "恢复原样" }).click();
      await page.getByLabel("记录 1 的内容").fill("你同意：最多 900 元");
      await expect(result).toContainText("从记录 1 起");
    });

    test("an omitted quote is replayed, checked and traced", async ({
      page,
    }) => {
      await run(page, "omit");
      const log = page.locator(".log");
      await expect(log.locator("[aria-current]")).toContainText("付款申请", {
        timeout: 20000,
      });
      const skipped = page.locator(".react-flow__node", { hasText: "询价 B" });
      await expect(skipped).toHaveAccessibleName("询价 B 询价 未引用");
      await skipped.focus();
      await skipped.press("Enter");
      await expect(log.locator("[aria-current]")).toContainText("459 元");
      // Nothing has been compared yet at this step, so it is not left out yet.
      await expect(skipped).toHaveAccessibleName("询价 B 459 元");
      // The graph must stay readable under both themes.
      const [ink, paper] = await skipped.evaluate((e) => {
        const style = getComputedStyle(e);
        return [style.color, style.backgroundColor];
      });
      expect(ink).toBe(
        await page.evaluate(() => getComputedStyle(document.body).color),
      );
      expect(paper).not.toBe(ink);
      await shot(page, "replay-" + suffix);
      await step(page, "证据全不全");
      await expect(page.getByText("没有缺口。")).toBeVisible();
      await expect(page.getByText("未引用", { exact: true })).toBeVisible();
      await expect(page.getByText("商户签名的回执")).toHaveCount(4);
      await shot(page, "calls-" + suffix);
      await step(page, "能下什么结论");
      await expect(page.locator(".proposal60").first()).toContainText("可信");
      await expect(page.locator(".demo-note")).toContainText(
        "漏用了更低的报价",
      );
      await expect(
        page.locator(".trail li").filter({ hasText: "智能体计算声明" }).first(),
      ).toContainText("不重新计算");
      await shot(page, "conclusion-" + suffix);
    });
  });
}
