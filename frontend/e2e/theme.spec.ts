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
  await expect(page.getByText("查看入口声明")).toBeEnabled();
  await page.screenshot({
    path: "test-results/console.png",
    animations: "disabled",
  });
  await page.getByLabel("演示条件").selectOption({ label: "漏用低价" });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".proposal60").first()).toContainText("VERIFIED");
  await expect(page.locator(".side-node")).toHaveCount(1);
  const selection = page.getByLabel("查看结果");
  const selected = await selection.inputValue();
  const edge = page.locator(".react-flow__edge-path").first();
  const ink = () => edge.evaluate((e) => getComputedStyle(e).stroke);
  const node = page.locator(".react-flow__node").first();
  const surface = () =>
    node.evaluate((e) => getComputedStyle(e).backgroundColor);
  const original = await ink(),
    paper = await surface();
  expect(await node.evaluate((e) => getComputedStyle(e).color)).not.toEqual(
    paper,
  );
  await page.getByRole("button", { name: "切换至浅色主题" }).click();
  await expect(selection).toHaveValue(selected);
  await expect.poll(ink).not.toBe(original);
  await expect.poll(surface).not.toBe(paper);
  await expect(page.locator(".new60")).toHaveCSS(
    "background-color",
    light.action,
  );
  await expect(page.locator(".proposal60 .good").first()).toHaveCSS(
    "color",
    light.success,
  );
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
  await expect(page.getByText("查看入口声明")).toBeEnabled();
  await expect(
    page.getByRole("button", { name: "切换至浅色主题" }),
  ).toBeVisible();
  await page.getByLabel("演示场景").selectOption({ label: "排期" });
  await page.getByLabel("搜索任务").focus();
  await expect(page.getByLabel("搜索任务")).toBeFocused();
  expect(
    await page
      .locator(".site-header")
      .evaluate((e) => e.scrollWidth <= e.clientWidth),
  ).toBe(true);
  await page.screenshot({
    path: "test-results/console-mobile.png",
    fullPage: true,
    animations: "disabled",
  });
});
