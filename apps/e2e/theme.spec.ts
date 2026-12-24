import { test, expect } from "@playwright/test";
import { light } from "./colors";

test("graphite theme follows the workbench across reload and preserves the selected evidence", async ({
  page,
}) => {
  await page.goto("/app");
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
  await page.getByText(/演示设置/).click();
  await page.getByLabel("演示条件").selectOption({ label: "漏用低价" });
  await page.getByText("查看入口声明").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".proposal60").first()).toContainText("可信");
  await page.getByText("查看全部证据").click();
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
  await expect(page.locator(".proposal60 .tag.good").first()).toHaveCSS(
    "color",
    light.success,
  );
  await expect(dark).toBeVisible();
});
