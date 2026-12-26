import { expect, test, type Locator, type Page } from "@playwright/test";
import { choose, fits, shot } from "../external/pages";

async function simulate(page: Page, fixture: string) {
  await choose(page, false, fixture);
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".quotes .picked")).toContainText(
    /A 家，已选.*486/,
  );
  await fits(page);
}

async function follow(page: Page, row: Locator, title: string) {
  const link = row.getByRole("link", { name: "查看调用链" });
  const target = new URL((await link.getAttribute("href"))!, page.url());
  const next = page.context().waitForEvent("page");
  await link.click();
  const trace = await next;
  await expect(trace.getByLabel("追溯起点")).toHaveValue(
    target.searchParams.get("event")!,
  );
  await expect(trace.locator(".graph-stage .origin")).toContainText(title);
  await fits(trace);
  return trace;
}

async function expand(trace: Page, label: string) {
  if (trace.viewportSize()?.width === 390)
    await trace.getByRole("button", { name: "证据详情", exact: true }).click();
  const panel = trace.locator("#trace-detail details").filter({
    has: trace.locator("summary").filter({ hasText: label }),
  });
  await panel.locator("summary").click();
  await expect(panel).toHaveAttribute("open", "");
  await fits(trace);
  return panel;
}

for (const width of [1440, 390]) {
  test.describe("signed purchase evidence at " + width, () => {
    test.use({ viewport: { width, height: width === 390 ? 844 : 900 } });

    test("the receipt and refusal follow distinct one-level delegations", async ({
      page,
    }) => {
      await simulate(page, "重复派单");
      const denied = page
        .locator(".outcome p")
        .filter({ hasText: "下单申请 · 未通过 · 超出你授权的执行次数" });
      await expect(denied).toBeVisible();
      await expect(page.locator(".receipt-row")).toHaveCount(1);
      await shot(page, "duplicate-" + width);
      const recipients = [];
      for (const [row, title] of [
        [page.locator(".receipt-row"), "商户接单"],
        [denied, "查询追溯结论"],
      ] as const) {
        const trace = await follow(page, row, title);
        const node = trace
          .locator(".react-flow__node")
          .filter({ hasText: "权限委派" });
        await expect(node).toContainText(/给 询价 [AB]/);
        const recipient = await node.locator(".node-text span").innerText();
        recipients.push(recipient);
        const proof = await expand(trace, "委派链 · 1 级");
        await expect(proof).toContainText("编排方 → " + recipient.slice(2));
        await expect(proof).toContainText("Merchant.EXEC_ORDER");
        await expect(proof).toContainText("禁止继续委派");
        await expect(proof).toContainText("48600");
        await shot(trace, "delegation-" + recipients.length + "-" + width);
        await trace.close();
      }
      expect(recipients.sort()).toEqual(["给 询价 A", "给 询价 B"]);
      await page.getByRole("button", { name: "确认付款" }).click();
      await expect(page.locator(".receipt-row")).toHaveCount(2);
    });

    test("B was signed for but not used in the comparison", async ({
      page,
    }) => {
      await simulate(page, "收到低价却没用");
      await expect(page.locator(".quotes tbody tr").nth(1)).toContainText(
        /B 家，未引用.*459/,
      );
      const trace = await follow(
        page,
        page.locator(".receipt-row"),
        "商户接单",
      );
      const graph = trace.locator(".graph-stage");
      const quote = graph
        .locator(".react-flow__node")
        .filter({ hasText: "询价 B" });
      await expect(quote).toContainText("459 元");
      const number = await quote.locator("small").innerText();
      await graph
        .locator(".react-flow__node")
        .filter({ hasText: "比价" })
        .click();
      await expect(graph.locator(".origin")).toContainText("比价");
      const proof = await expand(trace, "输入证据 · 3 项");
      await expect(proof).toContainText("ComparisonAgent · 完整覆盖");
      const input = proof
        .locator("div")
        .filter({ hasText: number + " 已提供" });
      await expect(input).toContainText("接收方确认");
      await expect(input).toContainText("收到 · 一致");
      await expect(input).toContainText("声明使用 · 否");
      await expect(input).toContainText("选中 · 否");
      await input.locator("p").first().scrollIntoViewIfNeeded();
      await shot(trace, "ignored-" + width);
    });

    test("an unconfirmed side call blocks an otherwise complete path", async ({
      page,
    }) => {
      await simulate(page, "有结果没确认");
      const denied = page
        .locator(".outcome p")
        .filter({ hasText: "下单申请 · 证据不完整" });
      await expect(denied).toBeVisible();
      await expect(page.locator(".receipt-row")).toHaveCount(0);
      const trace = await follow(page, denied, "查询追溯结论");
      const proof = await expand(trace, "完整性与执行资格");
      await expect(proof).toContainText("主路径 · 完整");
      await expect(proof).toContainText("授权范围 · 有缺口");
      await expect(proof).toContainText("询价 C · 旁支 · 没有确认");
      await shot(trace, "unconfirmed-" + width);
    });
  });
}
