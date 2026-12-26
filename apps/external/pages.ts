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

export async function deliver(
  page: Page,
  path: string,
  data: object,
  status: number,
) {
  const response = await page.request.post(path, {
    data,
    headers: {
      Origin: new URL("http://127.0.0.1:" + process.env.STACK_UI_PORT).origin,
    },
  });
  expect(response.ok()).toBeTruthy();
  const { mandate } = await response.json();
  const result = await page.request.post("/api/runs", {
    headers: {
      "Content-Type": "application/json",
      Origin: new URL("http://127.0.0.1:" + process.env.STACK_UI_PORT).origin,
    },
    data: Buffer.from(mandate, "base64"),
  });
  expect(result.status()).toBe(status);
}

export async function purchase(page: Page, condition = "正常比价") {
  await choose(page, false, condition);
  await page.getByText("确认授权并运行").click();
  await page.getByRole("button", { name: "确认付款" }).click();
  await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
  await expect(page.getByText("正在接收上报…")).toHaveCount(0);
  await page.getByText("查看全部证据").click();
}
