import { expect, test, type Page } from "@playwright/test";
import { fits, shot } from "./pages";
import type { View } from "../src/protocol/model";

async function deliver(page: Page, path: string, data: object, status: number) {
  const response = await page.request.post(path, { data });
  expect(response.ok()).toBeTruthy();
  const { mandate } = await response.json();
  const result = await page.request.post("/run/v1/runs", {
    headers: {
      "Content-Type": "application/json",
      Origin: new URL(page.url()).origin,
    },
    data: Buffer.from(mandate, "base64"),
  });
  expect(result.status()).toBe(status);
}

for (const mobile of [false, true]) {
  test(
    "historical purchase keeps its signed grant " +
      (mobile ? "mobile graphite" : "desktop"),
    async ({ page }) => {
      test.setTimeout(65000);
      if (mobile) await page.setViewportSize({ width: 390, height: 844 });
      await page.goto("/workbench");
      if (mobile)
        await page.getByRole("button", { name: "切换至石墨主题" }).click();
      await page.getByText("查看入口声明").click();
      await page.getByText("确认授权并运行").click();
      await page.getByRole("button", { name: "确认付款" }).click();
      await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
      const task = page.url(),
        path = "/api/tasks/" + task.split("/").at(-1);
      const read = async () =>
        (await (await page.request.get(path + "/intent-view")).json()) as View;
      const old = await read();
      const receipt = old.events
        .filter((e) => e.eventType === "EXEC_RESULT")
        .at(-1)!;
      const grant = page.locator(".grant-panel");
      await deliver(
        page,
        path + "/requests",
        {
          originalRequest: old.originalRequest
            .replace("500", "400")
            .replace("三家", "两家"),
        },
        200,
      );
      await page.reload();
      await expect(grant).toContainText("未扩大范围，仅记录");
      await deliver(
        page,
        path + "/requests",
        { originalRequest: old.originalRequest.replace("500", "600") },
        200,
      );
      await page.reload();
      await expect(grant).toContainText("声明 v3 · 尚未形成授权");
      const latest = (await read()).declarations.at(-1)!;
      await deliver(
        page,
        path + "/confirm",
        { version: 3, declarationDigest: latest.digest },
        202,
      );
      await expect.poll(async () => (await read()).state).toBe("ENDED");
      await page.reload();
      await expect(grant).toContainText("授权 v2 · 声明 v3");
      await expect(
        page.getByRole("button", { name: "确认付款" }),
      ).toBeVisible();
      const selector = page.getByLabel("查看授权版本");
      await selector.selectOption("1");
      await expect(grant).toContainText("只读查看历史授权");
      await expect(
        page.getByRole("button", { name: /确认付款|撤销授权|确认授权并运行/ }),
      ).toHaveCount(0);
      await page.reload();
      await expect(selector).toHaveValue("1");
      await page.locator('[data-kind="EXEC_RESULT"] a').last().press("Enter");
      const url = page.url();
      expect(new URL(url).searchParams.get("event")).toBe(receipt.id);
      await expect(grant).toContainText("授权 v1 · 声明 v1");
      await expect(grant).toContainText("当前任务 · 授权 v2");
      await expect(grant).toContainText("本次凭证直接确认了");
      await grant.getByText("授权范围与声明计划").click();
      await expect(grant.getByText(/金额.*500 元/).first()).toBeVisible();
      await grant.getByText("凭证与执行时间").click();
      await expect(grant.getByText(/执行方报告的执行时间/)).toBeVisible();
      await page.evaluate(() => window.scrollTo(0, 0));
      await shot(page, mobile ? "auth-phone" : "auth-desktop");
      await grant.getByText(/授权历史 ·/).click();
      await expect(grant.locator(".grant-timeline")).toContainText(
        "未扩大范围，仅记录",
      );
      await grant.getByRole("button", { name: /撤销记录/ }).press("Enter");
      await expect(page.locator("#trace-detail > b")).toContainText("撤销授权");
      await expect(page).toHaveURL(url);
      await page
        .locator("#trace-detail")
        .getByText(/返回起点/)
        .click();
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await page
        .locator('[data-field="amountMinor"]')
        .getByText("追溯字段")
        .click();
      await expect(page.locator(".field-canvas .WITNESS")).toHaveCount(3);
      await page.getByText("返回事件追溯").click();
      await page.reload();
      await expect(page).toHaveURL(url);
      await expect(grant).toContainText("授权 v1 · 声明 v1");
      await fits(page);
      await page.getByText("返回完整任务").click();
      await selector.selectOption("2");
      await page.getByRole("button", { name: "撤销授权", exact: true }).click();
      await expect(page.locator(".verdict")).toContainText("授权已撤销");
      await page.locator('[data-kind="EXEC_RESULT"] a').first().click();
      await expect(grant).toContainText("授权 v2 · 声明 v3");
      await expect(grant.locator(".say")).toContainText("600元");
      await page.route("**/trace-report", (r) =>
        r.fulfill({ status: 422, json: { integrity: { trusted: false } } }),
      );
      await page.getByText("重新核验").click();
      await expect(page.getByRole("alert")).toContainText("复验失败");
      await expect(grant).toHaveCount(0);
    },
  );
}
