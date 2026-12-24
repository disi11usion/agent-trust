import { expect, test } from "@playwright/test";
import { run, step } from "./pages";

// Every case against real services. Only the last two tests alter a response.
test.use({ contextOptions: { reducedMotion: "reduce" } });

test("a trusted purchase is paid only after confirmation", async ({ page }) => {
  await run(page, "normal");
  const pay = page.getByRole("button", { name: "确认付款" });
  await expect(pay).toBeVisible();
  await expect(page.getByText("已收款")).toHaveCount(0);
  await pay.press("Enter");
  await expect(page.locator(".diagram")).toContainText("已收款");
  await expect(pay).toHaveCount(0);
  await step(page, "能下什么结论");
  await expect(page.getByText("已执行，有签名回执")).toHaveCount(2);
  await expect(page.locator(".demo-note")).toContainText("选的就是最低价");
  await page.reload();
  await expect(page.locator(".log [aria-current]")).toContainText("收款");
  await step(page, "你同意了什么");
  await expect(page.getByText("已确认授权")).toBeVisible();
});
test("a missing quote and changed payee remain distinct", async ({ page }) => {
  await run(page, "missing");
  await step(page, "证据全不全");
  await expect(page.getByText(/自己签名承认了/)).toBeVisible();
  await step(page, "能下什么结论");
  await expect(page.locator(".demo-note")).toContainText("有一家没有报价");
  await run(page, "payee");
  await expect(page.getByRole("button", { name: "确认付款" })).toHaveCount(0);
  await step(page, "能下什么结论");
  const pay = page.locator(".proposal60").nth(1);
  await expect(pay).toContainText("不可信");
  await expect(pay).toContainText("收款方在付款这一步从 A 变成了 B");
  const drift = page.locator(".trail li.bad");
  await expect(drift).toContainText("本跳与直接依据不一致");
  await expect(drift).toContainText("来源无法确定");
});
test("another domain uses the same pages", async ({ page }) => {
  await run(page, "meeting");
  await expect(page.locator(".diagram")).toContainText("已预订");
  await step(page, "证据全不全");
  await expect(page.getByRole("cell", { name: "查日程 ann" })).toBeVisible();
  await step(page, "能下什么结论");
  await expect(page.locator(".demo-note")).toContainText("漏掉了一位参会人");
  // Both calendars that fed the slot are listed, the unused one is not.
  await expect(page.locator(".trail li", { hasText: "查日程" })).toHaveCount(2);
});
test("home examples submit the same order", async ({ page }) => {
  const orders = [];
  for (const [key, opinion] of [
    ["normal", "选的就是最低价"],
    ["missing", "有一家没有报价"],
    ["omit", "漏用了更低的报价"],
  ]) {
    await run(page, key);
    const view = await (
      await page.request.get(
        "/api/tasks/" + page.url().split("/").at(-1) + "/intent-view",
      )
    ).json();
    orders.push(view.proposals[0].content);
    await step(page, "能下什么结论");
    await expect(page.locator(".demo-note")).toContainText(opinion);
    // The home page repeats these results as fixed text.
    await page.goto("/");
    await expect(
      page.locator("article", { has: page.locator(`[href$="/${key}"]`) }),
    ).toContainText(opinion);
  }
  expect(orders[0]).toEqual(orders[1]);
  expect(orders[0]).toEqual(orders[2]);
  expect(orders[0]).toMatchObject({ merchantId: "A", amountMinor: "48600" });
});
test("untrusted evidence never retains an old decision", async ({ page }) => {
  await run(page, "normal");
  await step(page, "能下什么结论");
  await page.getByRole("link", { name: "在工作台查看全部证据" }).click();
  await expect(page.locator(".proposal60")).toHaveCount(2);
  // Start from a settled page, so only the button can ask for the altered answer.
  await page.reload();
  await expect(page.locator(".proposal60")).toHaveCount(2);
  await page.route("**/intent-view", (r) =>
    r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
  );
  await page.getByText("重新核验").click();
  await expect(page.getByRole("alert")).toContainText("复验失败", {
    timeout: 20000,
  });
  await expect(page.locator(".proposal60")).toHaveCount(0);
});
test("unknown tasks and missing inventories are reported", async ({ page }) => {
  await page.route("**/reconciliation", (r) => r.fulfill({ status: 503 }));
  await run(page, "normal");
  await step(page, "证据全不全");
  await expect(page.getByText("对账服务不可用")).toBeVisible({
    timeout: 20000,
  });
  await page.goto("/workbench/00000000-0000-4000-8000-000000000001");
  await expect(page.getByRole("alert")).toContainText("找不到任务");
  await page.goto("/cases/unknown");
  await expect(page).toHaveURL(/\/cases$/);
});
