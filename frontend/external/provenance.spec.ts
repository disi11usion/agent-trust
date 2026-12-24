import { expect, test, type Page } from "@playwright/test";
import type { EventReport } from "../src/protocol/model";
import { fits, shot } from "./pages";

async function run(page: Page, condition: string) {
  await page.goto("/workbench");
  await page.getByLabel("演示条件").selectOption({ label: condition });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
}

for (const mobile of [false, true]) {
  test(
    "receipt shows independent field sources on " +
      (mobile ? "mobile graphite" : "desktop light"),
    async ({ page }) => {
      if (mobile) await page.setViewportSize({ width: 390, height: 844 });
      await run(page, "正常比价");
      if (mobile)
        await page.getByRole("button", { name: "切换至石墨主题" }).click();
      await page.getByRole("button", { name: "确认付款" }).click();
      await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
      await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
      const detail = page.locator("#trace-detail");
      const line = (name: string) =>
        detail.locator('[data-field="' + name + '"]');
      await expect(line("payee")).toContainText("调用方提供");
      const url = page.url();
      const focus = new URL(url).searchParams.get("event")!;
      const response = await page.request.get(
        "/api/events/" + focus + "/trace-report",
      );
      expect(response.ok()).toBeTruthy();
      const report: EventReport = await response.json();
      const receipt = report.events.find((e) => e.id === focus)!;
      const root = (name: string) =>
        report.events.find(
          (e) =>
            e.id ===
            receipt.lineage!.find((f) => f.field === name)!.provenance.eventId,
        )!;
      await expect(line("payee")).toContainText("与上游一致");
      await expect(line("payee")).not.toContainText("签名回执见证");
      await expect(line("amountMinor")).toContainText("智能体计算声明");
      await expect(line("currency")).toContainText("签名回执见证");
      await line("payee").locator("summary").click();
      await expect(line("payee").getByText(/不能证明业务事实/)).toBeVisible();
      await fits(page);
      expect(
        await detail.evaluate((e) => e.scrollWidth <= e.clientWidth),
      ).toBeTruthy();
      await page.evaluate(() => window.scrollTo(0, 0));
      await shot(page, mobile ? "field-graphite" : "field-light");
      await line("payee")
        .getByRole("button", { name: "签名调用 #" + root("payee").eventNo })
        .press("Enter");
      await expect(detail.locator("> b")).toContainText("登记调用");
      await expect(detail).toContainText(root("payee").eventHash);
      await expect(page).toHaveURL(url);
      await expect(page.locator(".origin")).toHaveAttribute("data-id", focus);
      await detail.getByText(/起点执行依据/).click();
      await expect(detail.locator("> b")).toContainText("查询追溯结论");
      await detail.getByText(/返回起点/).click();
      await expect(detail.locator(".binding")).toContainText("执行依据已核验");
      await line("amountMinor").getByRole("button").click();
      await expect(detail.locator("> b")).toContainText(
        "#" + root("amountMinor").eventNo,
      );
      await expect(line("priceMinor")).toContainText("与签名回执一致");
      await expect(line("priceMinor")).toContainText("签名回执见证");
      await expect(line("payee")).toContainText("与调用参数一致");
      await expect(line("amountMinor")).toContainText("未核验业务公式");
      await expect(page).toHaveURL(url);
      await fits(page);
    },
  );
}

test("changed payee keeps expected source separate in Chinese and raw views", async ({
  page,
}) => {
  await run(page, "替换收款方");
  const row = page.locator('[data-field="payee"]');
  await expect(row).toContainText("发生偏移");
  await expect(row).toContainText("来源无法确定");
  await expect(row).toContainText("预期值来源");
  await page.getByText("显示原始字段").click();
  await expect(row).toContainText("UNRESOLVED");
  await expect(row).toContainText("PARAMETER_DRIFT");
  await page.locator('[data-kind="EXEC_REQ"] a').last().click();
  await expect(row).toContainText("预期值来源");
  await expect(row).not.toContainText("签名回执见证");
});
