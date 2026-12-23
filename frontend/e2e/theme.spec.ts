import { test, expect } from "@playwright/test";
import { light } from "./colors";

test("graphite theme follows the workbench across reload and preserves the selected evidence", async ({
  page,
}) => {
  await page.goto("/workbench");
  const dark = page.getByRole("button", { name: "切换至石墨主题" });
  await dark.focus();
  await dark.press("Enter");
  await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
  await page.reload();
  await expect(
    page.getByRole("button", { name: "切换至浅色主题" }),
  ).toBeVisible();
  await expect(page.getByText("生成授权摘要")).toBeEnabled();
  await page.screenshot({
    path: "test-results/console.png",
    animations: "disabled",
  });
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "遗漏 B 低价旁支" }).click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect(page.locator(".react-flow__node.side")).toHaveCount(1);
  await expect(page.locator(".react-flow__node.denied")).toHaveCount(1);
  const heading = await page.locator(".event-detail h3").innerText();
  const edge = page.locator(".react-flow__edge-path").first();
  const ink = () => edge.evaluate((e) => getComputedStyle(e).stroke);
  const graphite = await ink();
  const normalNode = page
    .locator(".react-flow__node:not(.side):not(.denied)")
    .first();
  const surface = () =>
    normalNode.evaluate((e) => getComputedStyle(e).backgroundColor);
  const graphiteSurface = await page
    .locator(".topbar")
    .evaluate((e) => getComputedStyle(e).backgroundColor);
  await expect.poll(surface).toBe(graphiteSurface);
  const controlInk = await page
    .locator(".react-flow__controls-button")
    .first()
    .evaluate((e) => getComputedStyle(e).color);
  expect(controlInk).toBe(
    await page.locator(".topbar").evaluate((e) => getComputedStyle(e).color),
  );
  await page.screenshot({
    path: "test-results/console-trace.png",
    animations: "disabled",
  });
  await page.getByRole("button", { name: "切换至浅色主题" }).click();
  await expect(page.locator(".event-detail h3")).toHaveText(heading);
  await expect(page.locator(".decision strong")).toHaveText("DENY");
  await expect.poll(ink).not.toBe(graphite);
  await expect.poll(surface).not.toBe(graphiteSurface);
  await expect(page.locator(".new-task")).toHaveCSS(
    "background-color",
    light.action,
  );
  await expect(page.locator(".decision strong")).toHaveCSS(
    "color",
    light.danger,
  );
  await page.reload();
  await expect(dark).toBeVisible();
});
test("theme switching works on a phone with browser storage disabled", async ({
  page,
}) => {
  await page.addInitScript(() =>
    Object.defineProperty(window, "localStorage", {
      get() {
        throw new DOMException("Denied", "SecurityError");
      },
    }),
  );
  await page.setViewportSize({ width: 320, height: 760 });
  await page.goto("/workbench");
  await page.getByRole("button", { name: "切换至石墨主题" }).click();
  await expect(page.getByText("生成授权摘要")).toBeEnabled();
  await expect(
    page.getByRole("button", { name: "切换至浅色主题" }),
  ).toBeVisible();
  await page.getByText("会议排期").click();
  await page.getByRole("button", { name: "打开任务历史" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).not.toBeVisible();
  expect(
    await page
      .locator(".topbar")
      .evaluate((e) => e.scrollWidth <= e.clientWidth),
  ).toBe(true);
  await page.screenshot({
    path: "test-results/console-mobile.png",
    fullPage: true,
    animations: "disabled",
  });
});
