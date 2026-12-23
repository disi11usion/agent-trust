import { test, expect } from "@playwright/test";
import { light } from "./colors";

test("meeting scheduling uses the same trace and gateway", async ({ page }) => {
  await page.goto("/workbench");
  await page.getByText("会议排期").click();
  await page.locator(".scenario-picker .select__trigger").first().click();
  await page.getByRole("option", { name: "ann、bob、cai" }).click();
  await expect(page.getByText("为ann,bob,cai预约一个30分钟会议")).toBeVisible();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("预订会议")).toBeVisible();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "遗漏最后一位参会人的日程" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(
    page.getByText("DECISION_INPUT:cai", { exact: true }),
  ).toBeVisible();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await page.getByRole("button", { name: /遗漏的日程/ }).click();
  await expect(page.locator(".event-detail h3")).toContainText(
    "CalendarAgent-cai",
  );

  await page.getByRole("button", { name: /新建/ }).first().click();
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").click();
  await expect(
    page.getByText(/已预订 · ann、bob、cai 12:00～12:30/),
  ).toBeVisible();
  await expect(page.locator(".decision strong")).toHaveText("ALLOW");
  await page.getByRole("button", { name: "开始", exact: true }).click();
  await expect(page.locator(".path-list")).toBeInViewport();
  await expect(page.locator(".path-list")).toContainText("FREE_IN_ALL_INPUTS");
  await expect(
    page.locator(".path-list button").filter({ hasText: "TRUSTED_TOOL" }),
  ).toHaveCount(3);
  await page
    .locator(".path-list button")
    .filter({ hasText: "CalendarAgent-bob · TRUSTED_TOOL" })
    .click();
  await expect(page.locator(".event-detail")).toContainText("INGEST");
  await expect(page.locator(".task", { hasText: "已预订" })).toHaveCount(1);
  await expect(page.getByRole("alert")).toHaveCount(0);
});

test("failure trace has signed calendar inputs and no booking", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page
    .getByRole("option", { name: "无共同空闲时段" })
    .click({ timeout: 4000 });
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision")).toContainText("NO_COMMON_SLOT");
  await expect(page.locator(".decision")).toContainText("未提出执行申请");
  await expect(page.locator(".event-detail h3")).toContainText(
    "SchedulerAgent",
  );
  await expect(page.locator(".timeline")).toContainText("INGEST");
  await expect(page.locator(".timeline")).not.toContainText("EXEC_REQ");
  await page.reload();
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision")).toContainText("NO_COMMON_SLOT");
});

test("a raw booking result is never a verified booking", async ({ page }) => {
  await page.goto("/workbench");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await page.route("**/reconstruct", async (route) => {
    const response = await route.fetch();
    const data = await response.json();
    data.execution = {
      ...data.execution,
      status: "UNKNOWN",
      gaps: ["UNPAIRED_BOOKING"],
      resource: null,
    };
    await route.fulfill({ response, json: data });
  });
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision")).toContainText("UNPAIRED_BOOKING");
  await expect(page.locator(".task .chip")).toHaveCSS("color", light.neutral);
  await expect(page.getByText(/已预订/)).toHaveCount(0);
  await page.reload();
  await expect(page.locator(".tip").first()).toContainText("尚未核验");
  await expect(page.getByText(/已预订/)).toHaveCount(0);
});

test("a late slot explains the simulation and reports the actual denial", async ({
  page,
}) => {
  await page.goto("/workbench");
  await page.getByText("会议排期").click();
  await page.getByText("生成授权摘要").click();
  await page.getByRole("button", { name: /模拟输入/ }).click();
  await page.getByRole("option", { name: "选了更晚的时段" }).click();
  await expect(page.locator(".scenario-note")).toContainText(
    "工作日最后一个时段",
  );
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect(page.locator(".decision")).toContainText("NOT_EARLIEST");
  await expect(page.getByText(/已预订/)).toHaveCount(0);
});
