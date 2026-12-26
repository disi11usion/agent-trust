import { choose } from "./pages";
import { expect, test } from "@playwright/test";
import { run } from "./pages";

test.use({ contextOptions: { reducedMotion: "reduce" } });

test("a trusted purchase is paid only after confirmation", async ({ page }) => {
  await run(page);
  const pay = page.getByRole("button", { name: "确认付款" });
  await expect(pay).toBeVisible();
  await expect(page.getByText("已收款")).toHaveCount(0);
  await pay.press("Enter");

  await expect(pay).toHaveCount(0);

  await expect(page.getByText("执行方已签名报告执行")).toHaveCount(2);
  await expect(page.locator(".quotes .picked")).toContainText(
    /A 家，已选.*486/,
  );
  await expect(page.locator(".demo-note")).toHaveCount(0);
  await expect(page.locator(".verdict")).not.toContainText(/最低价|最早时段/);
  await page.getByText("查看全部证据").click();
  await expect(page.locator(".diagram")).toContainText("已收款");
  await expect(page.getByText("执行方已签名报告执行")).toHaveCount(2);
  await page.reload();
  await expect(page.locator(".grant-panel")).toContainText("授权 v1");
});

test("the live order distinguishes a referenced quote from an unused one without rating it", async ({
  page,
}) => {
  await choose(page, false, "错选高价");
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".quotes .picked")).toContainText(
    /A 家，已选.*486/,
  );
  await expect(page.locator(".quotes tbody tr").nth(1)).toContainText(
    /B 家，已引用.*459/,
  );
  await expect(page.locator(".demo-note")).toHaveCount(0);
  await page.getByText("查看全部证据").click();
  await expect(page.locator(".diagram")).toContainText("选 A");
  await expect(page.locator("body")).not.toContainText(
    /没有选最低价|选的就是最低价|演示判断/,
  );
});

test("the live meeting shows reported schedules and choice only", async ({
  page,
}) => {
  await choose(page, true, "选择较晚时段");
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".receipt-row")).toContainText("17:30");
  await expect(page.locator(".schedules")).toContainText("ann");
  await expect(page.locator(".schedules")).toContainText("已引用");
  await expect(page.locator("body")).not.toContainText(
    /不是最早时段|选的就是最早时段|演示判断/,
  );
  await page.getByText("查看全部证据").click();
  await expect(page.locator(".diagram")).toContainText("17:30");
  await expect(page.locator("body")).not.toContainText(
    /不是最早时段|选的就是最早时段|演示判断/,
  );
});
