import { expect, test } from "@playwright/test";
import type { EventReport } from "../shared/src/model";
import { purchase, fits, shot } from "./pages";
for (const width of [1440, 390])
  test("live trace workspace at " + width, async ({ page }) => {
    await page.setViewportSize({ width, height: width === 390 ? 844 : 900 });
    await purchase(page, "漏用低价");
    await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
    const graph = page.locator(".graph-stage");
    const drawer = page.getByRole("button", { name: "证据详情", exact: true });
    const node = (id: string) =>
      graph.locator('.react-flow__node[data-id="' + id + '"]');
    await expect(graph.locator(".origin")).toContainText("收款");
    await expect
      .poll(() =>
        graph.evaluate((el) => {
          const frame = el
            .querySelector(".graph-scroll")!
            .getBoundingClientRect();
          const start = el.querySelector(".origin")!.getBoundingClientRect();
          return (
            start.height > 40 &&
            start.bottom <= frame.bottom &&
            start.top >= frame.top
          );
        }),
      )
      .toBe(true);
    await shot(page, "workspace-" + width);
    const focus = new URL(page.url()).searchParams.get("event")!;
    const report = async (id: string): Promise<EventReport> =>
      (
        await page.request.get(
          new URL("/trace-api/events/" + id + "/trace-report", page.url()).href,
        )
      ).json();
    const v = await report(focus);
    const byId = (id: string) => v.events.find((e) => e.id === id)!;
    const compare = v.events.find(
      (e) => e.eventType === "RETURN" && e.selected,
    )!;
    const unused = v.authorizationHistory[0].unused.find(
      (id: string) => byId(id).agentId === "SearchAgent-B",
    )!;
    expect(unused).toBeTruthy();
    await expect(node(unused)).toContainText("459 元");
    await expect(graph.locator(".next")).toHaveCount(0);
    await expect(graph.locator(".expand-steps")).toHaveCount(2);
    await graph.getByRole("button", { name: "展开 3 步" }).click();
    await expect(
      node(byId(focus).executionBinding!.verdictEventId),
    ).toBeVisible();
    await graph.getByText("收起步骤").click();
    await node(compare.id).click();
    await expect(node(compare.id)).toHaveClass(/origin/);
    const next = v.events.find(
      (e) => e.eventType === "EXEC_REQ" && e.used?.includes(compare.id),
    )!;
    await expect(node(next.id)).toHaveClass(/next/);
    await expect(
      graph.locator(".react-flow__edge.next path").first(),
    ).toHaveCSS("stroke-dasharray", "6px, 4px");
    await shot(page, "preview-" + width);
    await node(unused).click();
    await expect(node(unused)).toHaveClass(/origin/);
    await expect(graph.locator(".react-flow__edge.next")).toHaveCount(0);
    await node(byId(unused).used![0]).click();
    await expect(graph.locator(".react-flow__edge.next")).toHaveCount(3);
    await page.getByRole("button", { name: "专注模式" }).click();
    await expect(page.locator(".trace-header")).toBeHidden();
    await page.keyboard.press("Escape");
    await expect(page.locator(".trace-header")).toBeVisible();
    if (width === 390) await drawer.click();
    await expect(page.locator("#trace-detail")).toBeVisible();
    await page.getByRole("button", { name: "收起详情" }).click();
    await expect(drawer).toBeVisible();
    await page.getByRole("button", { name: "任务历史" }).click();
    await expect(page.getByLabel("搜索任务")).toBeVisible();
    await page.keyboard.press("Escape");
    const before = page.url();
    await page.getByRole("link", { name: "智能体", exact: true }).click();
    const comparison = page.getByRole("button", { name: "比价", exact: true });
    await expect(comparison.locator("svg").first()).toHaveClass(/lucide-scale/);
    await expect(
      page
        .getByRole("button", { name: "询价 A", exact: true })
        .locator("svg")
        .first(),
    ).toHaveClass(/lucide-store/);
    await page.getByPlaceholder("搜索名称、身份或动作").fill("COMPARE");
    await page.getByRole("button", { name: "比价", exact: true }).click();
    const profile =
      width === 390 ? page.getByRole("dialog") : page.locator(".profile");
    await expect(profile).toContainText("ComparisonAgent");
    await expect(profile.locator("h2 svg")).toHaveClass(/lucide-scale/);
    await expect(
      profile.getByText("AgentTrust 自描述证据协议（v60）", { exact: true }),
    ).toBeVisible();
    await expect(profile).toContainText("契约 v1");
    await expect(profile).toContainText("SEARCH.amountMinor");
    await shot(page, "profile-" + width);
    if (width === 390) await page.keyboard.press("Escape");
    await page.getByRole("link", { name: "返回调用链" }).click();
    await expect(page).toHaveURL(before);
    await fits(page);
  });
