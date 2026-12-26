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
  await expect(page.locator(".demo-note")).toContainText("选的就是最低价");
  await page.getByText("查看全部证据").click();
  await expect(page.locator(".diagram")).toContainText("已收款");
  await expect(page.getByText("执行方已签名报告执行")).toHaveCount(2);
  await page.reload();
  await expect(page.locator(".grant-panel")).toContainText("授权 v1");
});
