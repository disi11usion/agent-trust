import { expect, type Page } from "@playwright/test";

/** Run one case through its own page, using the real services. */
export async function run(page: Page, key: string) {
  await page.goto("/cases/" + key);
  await page.getByRole("button", { name: "交给入口智能体" }).click();
  await page.getByRole("button", { name: "确认授权并运行" }).click();
  await expect(page).toHaveURL(/\/cases\/\w+\/[0-9a-f-]{36}$/);
  await expect(page.getByRole("button", { name: "发生了什么" })).toBeEnabled();
  await expect(page.getByText("还在运行")).toHaveCount(0);
}
export async function step(page: Page, name: string) {
  await page
    .getByRole("navigation", { name: "步骤" })
    .getByRole("button", { name })
    .click();
}
export async function fits(page: Page) {
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth - window.innerWidth,
    ),
  ).toBeLessThanOrEqual(0);
}
export async function shot(page: Page, name: string) {
  await fits(page);
  await page.screenshot({ path: `test-results/${name}.png`, fullPage: true });
}
