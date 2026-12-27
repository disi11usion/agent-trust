import { choose, fits } from "./pages";
import { test, expect } from "@playwright/test";

test("sites isolate APIs and return focus after closing the mobile agent profile", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const trace = "http://127.0.0.1:" + (Number(process.env.STACK_UI_PORT) + 1);
  expect((await page.request.get("/trace-api/agents")).status()).toBe(404);
  expect((await page.request.get(trace + "/api/agents")).status()).toBe(404);
  await page.goto("/agents");
  await expect(page).toHaveURL(trace + "/agents");
  const signer = page.getByRole("button", {
    name: "编排方",
    exact: true,
  });
  await signer.press("Enter");
  await expect(page.getByRole("dialog")).toContainText("自报");
  await expect(page).toHaveURL(/agent=Orchestrator/);
  await page.keyboard.press("Escape");
  await expect(signer).toBeFocused();
  await fits(page);
});

for (const meeting of [false, true])
  test(
    "business receipt opens a read-only trace " +
      (meeting ? "meeting" : "purchase"),
    async ({ page: business, context }) => {
      let page = business;
      await choose(page, meeting);
      await page.getByText("确认授权并运行").click();
      if (!meeting) {
        const popup = page.waitForEvent("popup");
        const before = page.getByText("付款前查看调用链");
        const id = new URL(
          (await before.getAttribute("href"))!,
          page.url(),
        ).searchParams.get("event");
        await before.click();
        const preview = await popup;
        await expect(preview.locator(".next.react-flow__node")).toContainText(
          "等业务端确认",
        );
        expect(new URL(preview.url()).searchParams.get("event")).toBe(id);
        await preview.close();
        await page.getByRole("button", { name: "确认付款" }).click();
      }
      const receipts = page.locator('[data-kind="EXEC_RESULT"]');
      await expect(receipts).toHaveCount(meeting ? 1 : 2);
      await expect(
        page.getByText("业务端签名确认", { exact: true }).first(),
      ).toBeVisible();
      const task = page.url();
      const popup = page.waitForEvent("popup");
      const link = receipts.last().getByRole("link", { name: "查看调用链" });
      const id = new URL(
        (await link.getAttribute("href"))!,
        task,
      ).searchParams.get("event");
      await link.click();
      page = await popup;
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      expect(new URL(page.url()).searchParams.get("event")).toBe(id);
      expect(new URL(page.url()).origin).not.toBe(new URL(task).origin);
      const api = new URL("/trace-api/tasks", task).href;
      expect((await context.cookies(api)).map((c) => c.name)).toEqual([
        "agent_trust_viewer",
      ]);

      await expect(page.locator(".backward")).toBeVisible();
      await expect(
        page.getByRole("button", { name: /确认付款|撤销授权|确认授权并运行/ }),
      ).toHaveCount(0);
      const trace = page.url();
      await page.goto(
        new URL(task).origin +
          "/workbench" +
          new URL(trace).pathname +
          new URL(trace).search,
      );
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await page.route("**/trace-api/**", (route) =>
        route.fulfill({ status: 503, json: { reason: "ANCHOR_UNAVAILABLE" } }),
      );
      await page.getByRole("button", { name: "重新核验" }).click();
      await expect(page.getByRole("alert").first()).toContainText(
        "锚点暂不可用",
      );
      await expect(page.locator(".binding")).toHaveCount(0);
      page = business;
      await page.goto(task);
      await expect(receipts).toHaveCount(meeting ? 1 : 2);
      await page.route("**/api/tasks/**", (route) =>
        route.fulfill({ status: meeting ? 422 : 503 }),
      );
      await page.getByText("刷新结果").click();
      await expect(page.getByRole("alert").first()).toContainText(
        meeting ? "复验失败" : "不可用",
      );
      await expect(receipts).toHaveCount(0);
    },
  );
