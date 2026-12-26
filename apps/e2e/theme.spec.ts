import { test, expect } from "@playwright/test";
import { fits, choose } from "../external/pages";
test("both sites use local fonts, isolate APIs and preserve keyboard focus", async ({
  page,
}) => {
  const trace = "http://127.0.0.1:" + (Number(process.env.STACK_UI_PORT) + 1);
  expect((await page.request.get("/trace-api/agents")).status()).toBe(404);
  expect((await page.request.get(trace + "/api/agents")).status()).toBe(404);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/agents");
  await expect(page).toHaveURL(trace + "/agents");
  const signer = page.getByRole("button", { name: "编排方", exact: true });
  await signer.press("Enter");
  await expect(page.getByRole("dialog")).toContainText("自报");
  await expect(page).toHaveURL(/agent=Orchestrator/);
  await page.keyboard.press("Escape");
  await expect(signer).toBeFocused();
  await fits(page);
  await choose(page, false, "漏用低价");
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".quotes .picked")).toContainText(
    /A 家，已选.*486/,
  );
  await expect(page.locator(".quotes tbody tr").nth(1)).toContainText(
    /B 家，未引用.*459/,
  );
  await expect(page.locator(".demo-note")).toHaveCount(0);
  await fits(page);
  await page.getByText("查看全部证据").click();
  await expect(page.locator(".side-node")).toHaveCount(1);
  const node = page.locator(".react-flow__node").first();
  expect(await node.evaluate((e) => getComputedStyle(e).color)).not.toEqual(
    await node.evaluate((e) => getComputedStyle(e).backgroundColor),
  );
  await expect(page.getByRole("button", { name: /主题/ })).toHaveCount(0);
  await fits(page);
});
