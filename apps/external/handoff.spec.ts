import { test, expect } from "@playwright/test";

test("a failed run handoff retries only the original permit", async ({
  page,
}) => {
  await page.goto("/app");
  await page.getByText("查看入口声明").click();
  await expect(page.getByText("确认授权并运行")).toBeVisible();
  const deliveries: Buffer[] = [];
  let confirmations = 0;
  page.on("request", (request) => {
    if (request.url().endsWith("/confirm")) confirmations++;
  });
  await page.route("**/api/runs", async (route) => {
    deliveries.push(route.request().postDataBuffer()!);
    if (deliveries.length % 2 === 1) return route.fulfill({ status: 502 });
    await route.continue();
  });
  for (const [i, operation] of ["确认授权并运行", "确认付款"].entries()) {
    await page.getByRole("button", { name: operation }).click();
    const alert = page.getByRole("alert");
    await expect(alert).toContainText("凭证转交失败");
    await page.getByText("刷新结果").click();
    await expect(alert).toBeVisible();
    await page.getByRole("button", { name: "重试转交原凭证" }).click();
    await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(i + 1);
    await expect(alert).toHaveCount(0);
    expect(confirmations).toBe(i + 1);
    expect(deliveries).toHaveLength((i + 1) * 2);
    expect(deliveries[2 * i].equals(deliveries[2 * i + 1])).toBe(true);
  }
});

test("failed declaration delivery keeps the created task and retries the same bytes", async ({
  page,
}) => {
  await page.goto("/app");
  const deliveries: Buffer[] = [];
  let submissions = 0;
  page.on("request", (r) => {
    if (r.method() === "POST" && r.url().endsWith("/api/tasks")) submissions++;
  });
  await page.route("**/api/runs", async (route) => {
    deliveries.push(route.request().postDataBuffer()!);
    if (deliveries.length === 1) return route.fulfill({ status: 503 });
    await route.continue();
  });
  await page.getByText("查看入口声明").click();
  await expect(page).toHaveURL(/\/app\/[0-9a-f-]{36}$/);
  await expect(page.getByText("续发声明凭证")).toBeDisabled();
  await page.getByRole("button", { name: "重试转交原凭证" }).click();
  await expect(page.getByText("确认授权并运行")).toBeVisible();
  expect(submissions).toBe(1);
  expect(deliveries).toHaveLength(2);
  expect(deliveries[0].equals(deliveries[1])).toBe(true);
});

test("an expired run permit cannot be handed off again", async ({ page }) => {
  await page.clock.install();
  await page.goto("/app");
  await page.getByText("查看入口声明").click();
  await expect(page.getByText("确认授权并运行")).toBeVisible();
  await page.route("**/api/runs", (r) => r.fulfill({ status: 502 }));
  await page.getByText("确认授权并运行").click();
  const retry = page.getByRole("button", { name: "重试转交原凭证" });
  await expect(retry).toBeVisible();
  await page.clock.fastForward(65000);
  await expect(retry).toHaveCount(0);
  await expect(page.getByRole("alert")).toContainText("运行凭证已过期");
});
