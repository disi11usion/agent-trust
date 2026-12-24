import { test, expect, type Page } from "@playwright/test";
import { shot, fits } from "./pages";

async function task(page: Page, group = "采购", condition = "正常比价") {
  await page.goto("/workbench");
  await page.getByLabel("演示场景").selectOption({ label: group });
  await page.getByLabel("演示条件").selectOption({ label: condition });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  if (condition === "正常比价") {
    await page.getByRole("button", { name: "确认付款" }).click();
    await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
  }
  await page
    .locator(
      condition === "调高付款金额"
        ? '[data-kind="EXEC_REQ"] a'
        : '[data-kind="EXEC_RESULT"] a',
    )
    .last()
    .click();
  await expect(page.locator("#trace-detail")).toBeVisible();
}

for (const mobile of [false, true]) {
  test(
    "follow the amount through self fields and witness " +
      (mobile ? "graphite phone" : "light"),
    async ({ page, context }) => {
      if (mobile) await page.setViewportSize({ width: 390, height: 844 });
      await task(page);
      if (mobile)
        await page.getByRole("button", { name: "切换至石墨主题" }).click();
      const focus = page.url();
      await page
        .locator('[data-field="amountMinor"]')
        .getByText("追溯字段")
        .press("Enter");
      const canvas = page.locator(".field-canvas"),
        info = page.locator("#field-info");
      await expect(canvas.locator(".react-flow__node")).toHaveCount(12);
      await expect(canvas.locator(".react-flow__edge")).toHaveCount(11);
      await expect(canvas.locator(".WITNESS")).toHaveCount(3);
      await canvas.locator(".computed").press("Enter");
      await expect(info).toContainText("平台未核验业务计算公式");
      await expect(info.locator(".input-link")).toHaveCount(3);
      await expect(info).toContainText("self.priceMinor");
      await page.evaluate(() => window.scrollTo(0, 0));
      await shot(page, mobile ? "dag-mobile" : "dag-desktop");
      await info
        .locator(".input-link")
        .filter({ hasText: "self.priceMinor" })
        .getByRole("button")
        .click();
      await expect(info).toContainText("与签名回执一致");
      await info.locator(".input-link button").press("Enter");
      await expect(info.locator("h2").first()).toContainText("工具签名回执");
      await expect(info).toContainText("Merchant");
      await context.grantPermissions(["clipboard-read", "clipboard-write"]);
      await page.getByText("复制追溯链接").click();
      await expect(page.getByText("已复制")).toBeVisible();
      const copied = await page.evaluate(() => navigator.clipboard.readText());
      await page.reload();
      await expect(page).toHaveURL(copied);
      await expect(info.locator("h2").first()).toContainText("工具签名回执");
      await page.getByLabel("追溯字段", { exact: true }).selectOption("payee");
      await expect(canvas.locator(".PARAMETER")).toHaveCount(1);
      await expect(canvas.locator(".WITNESS")).toHaveCount(0);
      await page.getByText("查看起点执行依据").click();
      await expect(page.locator("#trace-detail > b")).toContainText(
        "查询追溯结论",
      );
      await page.goBack();
      await page.getByText("返回事件追溯").click();
      await expect(page).toHaveURL(focus);
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await page
        .locator(".backward .computed,.backward .react-flow__node")
        .filter({ hasText: "比价" })
        .first()
        .click();
      await page
        .locator('[data-field="amountMinor"]')
        .getByText("追溯字段")
        .click();
      await expect(canvas.locator(".SELECTED_FROM")).toHaveCount(1);
      const params = new URL(page.url()).searchParams;
      expect(params.get("event")).not.toBe(params.get("fieldEvent"));
      await fits(page);
    },
  );
}

test("calendar gathers every reported lookup and parameter", async ({
  page,
}) => {
  await task(page, "排期", "正常排期");
  await page.locator('[data-field="start"]').getByText("追溯字段").click();
  await expect(page.locator(".field-canvas .PARAMETER")).toHaveCount(3);
  await expect(page.locator(".field-canvas .generated")).toHaveCount(3);
  await page.locator(".field-canvas .computed").click();
  await expect(page.locator("#field-info .input-link")).toHaveCount(6);
  await page.evaluate(() => window.scrollTo(0, 0));
  await shot(page, "dag-calendar");
});

test("drift only shows expected dependency, invalid or unverified fields clear the graph", async ({
  page,
}) => {
  await task(page, "采购", "调高付款金额");
  await page
    .locator('[data-field="amountMinor"]')
    .getByText("追溯字段")
    .click();
  await expect(page.locator(".field-canvas .EXPECTED")).toHaveCount(1);
  await expect(page.locator("#field-info")).toContainText("预期，传递中断");
  const url = page.url();
  await page.goto(url.replace("field=amountMinor", "field=missing"));
  await expect(page.getByRole("alert")).toContainText("找不到该字段");
  await expect(page.locator(".field-canvas")).toHaveCount(0);
  await page.goto(url);
  await expect(page.locator(".field-canvas")).toBeVisible();
  await page.route("**/trace-report*", (r) =>
    r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
  );
  await page.getByText("重新核验").click();
  await expect(page.getByRole("alert")).toContainText("复验失败");
  await expect(page.locator(".field-canvas")).toHaveCount(0);
});
