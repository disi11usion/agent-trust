import { expect, type Page } from "@playwright/test";

export async function choose(page: Page, meeting = false, condition?: string) {
  await page.goto("/app");
  for (const name of meeting
    ? ["预约会议", "ann", "bob", "cai", "30 分钟"]
    : ["采购机械键盘", "三家", "买最低价的", "500 元"]) {
    const button = page.getByRole("button", { name, exact: true });
    if ((await button.getAttribute("aria-pressed")) !== "true")
      await button.press("Enter");
  }
  if (condition)
    await page
      .getByLabel("模拟智能体的表现")
      .selectOption({ label: condition });
  await page.getByText("核对需求").click();
}
export async function run(page: Page) {
  await choose(page);
  await page.getByText("确认授权并运行").click();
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
