import { expect, test } from "@playwright/test";
import { purchase } from "./pages";

test("refocus in place, ignore a late response and clear the graph on failure", async ({
  page,
}) => {
  await purchase(page);
  await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
  const graph = page.locator(".backward");
  const node = (label: string) =>
    graph.locator(".react-flow__node").filter({ hasText: label });
  const start = page.getByLabel("追溯起点");
  await expect(graph.locator(".origin")).toContainText("收款");
  const original = await start.inputValue();
  const scale = () =>
    graph
      .locator(".react-flow__viewport")
      .evaluate((el) => new DOMMatrix(getComputedStyle(el).transform).a);
  const before = await scale();
  await page.getByRole("button", { name: "缩小" }).click();
  await expect.poll(scale).toBeLessThan(before);
  const zoom = await scale();
  const viewport = await graph.locator(".react-flow__viewport").elementHandle();
  const selected = node("比价");
  const target = (await selected.getAttribute("data-id"))!;
  const next = node("询价 A");
  const second = (await next.getAttribute("data-id"))!;
  const gate = Promise.withResolvers<void>();
  const waiting = Promise.withResolvers<void>();
  const done = Promise.withResolvers<void>();
  await page.route(
    "**/events/" + target + "/trace-report",
    async (r) => {
      const response = await r.fetch();
      waiting.resolve();
      await gate.promise;
      await r.fulfill({ response });
      done.resolve();
    },
    { times: 1 },
  );
  await selected.evaluate((el) => el.scrollIntoView({ block: "center" }));
  const scroll = await page.evaluate(() => window.scrollY);
  const graphTop = await graph.evaluate((el) => el.getBoundingClientRect().top);
  await selected.click();
  await waiting.promise;
  await expect(page.getByText(/正在核验新起点/)).toBeVisible();
  await expect(start).toHaveValue(original);
  await expect(graph.locator(".origin")).toContainText("收款");
  await next.click();
  await expect(start).toHaveValue(second);
  gate.resolve();
  await done.promise;
  await expect(graph.locator(".origin")).toContainText("询价 A");
  await expect(page.getByLabel("查看事件")).toHaveValue(second);
  expect(await viewport!.evaluate((el) => el.isConnected)).toBe(true);
  expect(await page.evaluate(() => window.scrollY)).toBe(scroll);
  expect(
    await graph.evaluate((el) => el.getBoundingClientRect().top),
  ).toBeCloseTo(graphTop, 0);
  await expect.poll(scale).toBeCloseTo(zoom);
  await page.goBack();
  await expect(start).toHaveValue(target);
  await expect(graph.locator(".origin")).toContainText("比价");
  await page.route("**/trace-report", (r) =>
    r.fulfill({ status: 422, json: {} }),
  );
  await node("询价 A").click();
  await expect(page.getByRole("alert")).toContainText("复验失败");
  await expect(graph).toHaveCount(0);
  await expect(page.locator("#trace-detail")).toHaveCount(0);
});
