import { test, expect, type Page } from "@playwright/test";

async function run(page: Page, scenario: string) {
  await page.getByText("生成授权摘要").click();
  await page.getByText("确认授权并运行").waitFor();
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: scenario }).click();
  await page.getByText("确认授权并运行").click();
}

test("rejection is independent and persists on reload", async ({ page }) => {
  await page.goto("/workbench");
  await page.locator(".scenario-picker .select__trigger").click();
  await page.getByRole("option", { name: "仅查询和比价" }).click();
  await run(page, "尝试越权付款");
  const audit = page.locator(".audit-rejection");
  await expect(audit).toContainText("受理前拒绝");
  await page.reload();
  await expect(audit).toContainText("PaymentAgent");
  await expect(audit).toContainText("签名已核实");
  await expect(audit).toContainText("上游事件已核实");
  await expect(page.locator(".decision")).toHaveCount(0);
  await expect(page.getByText("执行模拟付款")).toHaveCount(0);
  await page.screenshot({ path: "test-results/rejected.png" });
});

for (const compact of [false, true]) {
  test(
    "tie preserves allowance and links exposure " +
      (compact ? "mobile graphite" : "desktop light"),
    async ({ page }) => {
      if (compact) await page.setViewportSize({ width: 390, height: 844 });
      await page.goto("/workbench");
      if (compact)
        await page.getByRole("button", { name: "切换至石墨主题" }).click();
      await run(page, "同价比价与外部文本");
      await expect(page.locator(".decision")).toContainText("ALLOW");
      await expect(page.locator(".risk-signal")).toContainText(
        "无法证明该内容决定了最终选择",
      );
      await expect(page.locator(".risk-signal blockquote")).toHaveCount(1);
      const source = page.getByRole("button", { name: /^来源 #/ });
      await source.focus();
      await source.press("Enter");
      await expect(page.locator("#event-detail")).toContainText(
        "EXTERNAL_UNTRUSTED",
      );
      await expect(page.locator(".react-flow__node.traced")).toHaveCount(6);
      await expect(page.locator(".react-flow__node.traced.side")).toHaveCount(
        1,
      );
      await page.locator(".risk-signal").scrollIntoViewIfNeeded();
      await page.screenshot({
        path: "test-results/tied-" + compact + ".png",
        animations: "disabled",
      });
      await page.getByRole("button", { name: /^决策 #/ }).click();
      await expect(page.locator("#event-detail")).toContainText(
        "DECISION · COMPARE",
      );
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth,
        ),
      ).toBeTruthy();
      await page.reload();
      await page.getByRole("button", { name: "重建调用链" }).click();
      await expect(page.locator(".risk-signal")).toContainText(
        "ComparisonAgent",
      );
    },
  );
}
test("payee source blocks execution", async ({ page }) => {
  await page.goto("/workbench");
  await run(page, "外部收款方");
  await expect(page.locator(".risk-signal")).toContainText("已确认违规");
  await page.getByRole("button", { name: /查询输入/ }).click();
  await expect(page.locator(".forward-hit")).toContainText("字段违规 · 收款方");
  await expect(page.locator(".decision")).toContainText("DENY");
  await page.locator(".risk-signal button").first().click();
  await expect(page.locator("#event-detail")).toContainText(
    "EXTERNAL_UNTRUSTED",
  );
});
test("unrelated text does not reach effective decision", async ({ page }) => {
  await page.goto("/workbench");
  await run(page, "无关旁支接触外部文本");
  await expect(page.locator(".decision")).toContainText("ALLOW");
  await expect(page.locator(".risk-signal")).toHaveCount(0);
  await page.getByRole("button", { name: /查询输入/ }).click();
  await expect(page.locator("#forward")).toContainText("未到达关键申请");
});
test("tool statuses distinguish timeout and retry", async ({ page }) => {
  await page.goto("/workbench");
  await run(page, "搜索失败后重试");
  await page.locator(".inspector .tool-audit summary").click();
  await expect(page.locator(".tool-audit div")).toHaveCount(4);
  await expect(page.locator(".tool-audit")).toContainText("超时");
  await expect(page.locator(".tool-audit")).toContainText("重试");
});

for (const compact of [false, true]) {
  test(
    "forward lookup jumps to a verified request " + compact,
    async ({ page }) => {
      if (compact) await page.setViewportSize({ width: 390, height: 844 });
      await page.goto("/workbench");
      if (compact)
        await page.getByRole("button", { name: "切换至石墨主题" }).click();
      await run(page, "同价比价与外部文本");
      // The task graph can render before the initial reconstruction enables keyboard actions.
      const query = page.getByRole("button", { name: /查询输入/ });
      await expect(query).toBeEnabled();
      await query.press("Enter");
      await expect(query).toHaveAttribute("aria-pressed", "true");
      const hits = page.locator(".forward-hit");
      await expect(hits).toHaveCount(2);
      await expect(hits.first()).toContainText("仅接触");
      await expect(hits.last()).toContainText("付款申请");
      await page.locator("#forward").scrollIntoViewIfNeeded();
      await page.screenshot({
        path: "test-results/forward-" + compact + ".png",
        animations: "disabled",
      });
      await hits.first().press("Enter");
      await expect(page.locator(".decision")).toContainText("裁决明细已核验");
      await expect(page.locator(".decision")).toContainText(
        "后续执行核对 · 已执行",
      );
      await expect(page.locator("#event-detail")).toContainText(
        "EXEC_REQ · CREATE_ORDER",
      );
      await expect(
        page.locator(".react-flow__node.traced").first(),
      ).toBeAttached();
      await expect(page.locator("#evidence")).toBeFocused();
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth,
        ),
      ).toBeTruthy();
    },
  );
}
test("forward query hides stale responses", async ({ page }) => {
  await page.goto("/workbench");
  await run(page, "外部收款方");
  await page.route("**/sources/*/requests", async (route) => {
    const response = await route.fetch();
    const json = await response.json();
    await route.fulfill({ response, json: { ...json, taskId: "other" } });
  });
  await page.getByRole("button", { name: /查询输入/ }).click();
  await expect(page.locator("#forward")).toContainText("无法核实");
  await expect(page.locator(".forward-hit")).toHaveCount(0);
});
