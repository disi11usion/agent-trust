import { expect, test } from "@playwright/test";
import { run, step } from "./pages";

test.use({ contextOptions: { reducedMotion: "reduce" } });

test("a trusted purchase is paid only after confirmation", async ({ page }) => {
  await run(page, "normal");
  const pay = page.getByRole("button", { name: "确认付款" });
  await expect(pay).toBeVisible();
  await expect(page.getByText("已收款")).toHaveCount(0);
  await pay.press("Enter");

  await expect(pay).toHaveCount(0);

  await expect(page.getByText("已执行，有签名回执")).toHaveCount(2);
  await expect(page.locator(".demo-note")).toContainText("选的就是最低价");
  await page.getByText("查看分步讲解").click();
  await expect(page).toHaveURL(/\/cases\/\w+\/[0-9a-f-]{36}$/);
  await expect(page.getByRole("button", { name: "发生了什么" })).toBeEnabled();
  await expect(page.getByText("还在运行")).toHaveCount(0);
  await expect(page.locator(".diagram")).toContainText("已收款");
  await step(page, "能下什么结论");
  await expect(page.getByText("已执行，有签名回执")).toHaveCount(2);
  await page.reload();
  await expect(page.locator(".log [aria-current]")).toContainText("收款");
  await step(page, "你同意了什么");
  await expect(page.getByText("已确认授权")).toBeVisible();
});
