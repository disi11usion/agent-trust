// Standalone Chrome probe for the temporary, read-only printing stack.
import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
const { port, task, event, cookies } = JSON.parse(readFileSync(0, "utf8"));
const baseURL = "http://127.0.0.1:" + port;
const browser = await chromium.launch({ channel: "chrome" });
try {
  const context = await browser.newContext({
    baseURL,
    viewport: { width: 390, height: 844 },
  });
  await context.addCookies(cookies.map((c) => ({ ...c, httpOnly: true })));
  const page = await context.newPage();
  await page.goto("/" + task + "?event=" + event);
  const detail = page.locator("#trace-detail");
  await page.getByRole("button", { name: "证据详情", exact: true }).click();
  await detail.getByText("原始事件与摘要").click();
  await expect(detail.locator("pre").first()).toContainText("ambiguous");
  await expect(page.locator("body")).not.toContainText("sealed-");
  await detail.getByText(/^字段来源 ·/).click();
  await detail.locator('[data-field="mirror"]').getByText("追溯字段").click();
  const info = page.locator("#field-info");
  await expect(info).toContainText("已隐藏");
  await expect(page.locator(".field-canvas .CANDIDATE")).toHaveCount(2);
  await page.getByText("显示原始字段").click();
  await expect(page.locator("body")).not.toContainText("sealed-");
  await expect(page.getByText(/复制来源不唯一/).first()).toBeVisible();
  await page.getByLabel("追溯字段", { exact: true }).selectOption("gap");
  await expect(info).toContainText("ABSENT.value");
  await expect(info).toContainText("调用参数缺失");
  await expect(info).toContainText("智能体计算声明");
  await page.getByLabel("追溯字段", { exact: true }).selectOption("total");
  await expect(page.locator(".field-canvas .react-flow__node")).toHaveCount(6);
  await expect(page.locator(".field-canvas .react-flow__edge")).toHaveCount(6);
  const report = await (
    await page.request.get("/trace-api/tasks/" + task + "/view")
  ).json();
  const reused = report.events.find((e) => e.content?.outcome === "NO_DATA");
  await page.goto("/" + task + "?event=" + reused.id + "&field=tally");
  await expect(page.locator(".field-canvas .FAILURE")).toHaveCount(1);
  await expect(info).toContainText("计算输入具备对应证据");
  await page.locator(".field-canvas .FAILURE").click();
  await expect(info).toContainText("签名失败结果");
  await expect(info).toContainText("NO_DATA");
  const merged = report.events.find((e) => e.content?.totalValue === "10");
  await page.goto("/" + task + "?event=" + merged.id + "&field=totalValue");
  const drift = page.locator(".drift-panel");
  await expect(drift.locator("> summary")).toContainText("首次可观察偏移 2 处");
  await drift.locator("> summary").click();
  await expect(drift.getByText("切换到此申请追溯")).toHaveCount(2);
  await expect(page.locator(".field-canvas .first-drift")).toHaveCount(2);
  const hidden = report.events.find((e) =>
    e.lineage?.some((f) => f.field === "privateCopy"),
  );
  await page.goto("/" + task + "?event=" + hidden.id + "&field=privateCopy");
  await drift.locator("> summary").click();
  await expect(drift.locator(".drift-values").first()).toContainText("已隐藏");
  await page.getByText("显示原始字段").click();
  await expect(page.locator("body")).not.toContainText(
    /private-old|private-sent|private-new/,
  );
  // This proposal was used by the executor, but the signed retry explicitly omitted it.
  const receipt = report.events.find((e) => e.eventType === "EXEC_RESULT");
  const source = receipt.executionBinding.requestEventId;
  const ignored = report.events.find(
    (e) =>
      e.eventType === "RETURN" &&
      !e.used.length &&
      report.events.some(
        (c) => c.attemptId === e.attemptId && c.provided?.includes(source),
      ),
  );
  expect(report.authorizationHistory[0].unused).not.toContain(source);
  await page.goto("/" + task + "?event=" + ignored.id);
  const local = page.locator(
    '.backward .react-flow__node[data-id="' + source + '"]',
  );
  await expect(local).toContainText("提供但未用");
  await expect(local).not.toHaveClass(/unused/);
  await expect(detail).toContainText("提供但未用");
  await local.press("Enter");
  await expect(detail).toContainText("未声明使用此结果");
  await page.goto("/" + task + "?event=" + receipt.id);
  await expect(local).toBeVisible();
  await expect(local).not.toHaveClass(/unused|branch/);
  await expect(local).not.toContainText("提供但未用");
  console.log(
    "Local UNUSED source, retry result and actual receipt",
    report.events.find((e) => e.id === source).eventNo,
    ignored.eventNo,
    receipt.eventNo,
  );
  console.log(
    "Two first drifts, shared proposals and redacted values verified in Chrome",
  );
  console.log(
    "Read-only Chrome print graph: sensitive aliases, missing inputs and diamond passed",
  );
} finally {
  await browser.close();
}
