import { test, expect } from "@playwright/test";
import { fits, choose } from "./pages";
for (const width of [1440, 390])
  test(
    "navigate evidence and restore the signer at " + width,
    async ({ page }) => {
      test.setTimeout(65000);
      await page.setViewportSize({ width, height: 915 });
      async function capture(name: string) {
        await fits(page);
        await page.screenshot({
          path: "test-results/" + name + width + ".png",
          animations: "disabled",
        });
      }
      await page.goto("/");
      await capture("start");
      for (const title of ["追溯规则", "防篡改", "我的订单", "提交需求"]) {
        await page.getByRole("link", { name: title, exact: true }).click();
        await capture(title);
      }
      await choose(page, false, "漏用低价");
      await capture("review");
      await page.getByText("确认授权并运行").click();
      await page.getByText("付款前查看调用链").waitFor();
      await capture("pay");
      await page.getByRole("button", { name: "确认付款" }).click();
      await expect(page.locator(".receipt-row")).toHaveCount(2);
      await capture("order");
      await page.getByText("查看全部证据").click();
      await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await capture("simple");
      const signer = page.locator("#trace-detail .signer");
      await signer.press("Enter");
      await expect(page.getByRole("dialog")).toContainText("商户");
      await capture("signer");
      await page.keyboard.press("Escape");
      await expect(signer).toBeFocused();
      await page
        .getByRole("button", { name: "金额", exact: true })
        .press("Enter");
      await expect(page.locator(".highlight").first()).toBeVisible();
      await expect(page.locator(".money")).toContainText("486 元");
      await expect(page.locator(".money")).toContainText("运费");
      await page
        .getByRole("button", { name: "详细", exact: true })
        .press("Enter");
      await expect(page.locator(".record-link").first()).toBeVisible();
      await page.locator(".backward").scrollIntoViewIfNeeded();
      await capture("detail");
      await page
        .locator(".record-link")
        .filter({ hasText: "登记调用" })
        .first()
        .press("Enter");
      await expect(page.locator("#trace-detail > b")).toContainText("登记调用");
      const link = page.url();
      await page.reload();
      await expect(page).toHaveURL(link);
      await expect(page.locator("#trace-detail > b")).toContainText("登记调用");
      await page.getByText(/回到关键执行点/).click();
      await expect(page.locator(".origin")).toContainText("收款");
      await page.getByRole("link", { name: "智能体", exact: true }).click();
      await expect(page.locator(".directory .signer")).toHaveCount(13);
      await capture("agents");
    },
  );
test("unreachable options reset before the next declaration", async ({
  page,
}) => {
  await page.goto("/");
  for (const name of ["采购机械键盘", "两家", "买最低价的", "500 元"])
    await page.getByRole("button", { name, exact: true }).click();
  const select = page.getByLabel("模拟智能体的表现");
  await select.selectOption("PRICE_UP");
  await page.getByRole("button", { name: "300 元", exact: true }).click();
  await expect(select).toHaveValue("STANDARD");
  await expect(page.getByRole("status")).toContainText("已恢复正常");
  await page.getByText("只查价格，不买").click();
  await expect(select.locator("option")).toHaveCount(7);
  await page.getByText("核对需求").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.getByRole("heading", { name: "已查询" })).toBeVisible();
  await expect(page.locator(".demo-note")).toHaveCount(0);
});
