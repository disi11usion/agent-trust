// Real signed settlement fixture from the isolated test stack, supplied over stdin.
import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";
const { port, task, event, cookies } = JSON.parse(readFileSync(0, "utf8"));
const baseURL = "http://127.0.0.1:" + port;
const browser = await chromium.launch({ channel: "chrome" });
try {
  const context = await browser.newContext({ baseURL });
  await context.addCookies(cookies.map((c) => ({ ...c, httpOnly: true })));
  const page = await context.newPage();
  await page.goto("/" + task + "?event=" + event);
  await page.getByText(/^历史授权 ·/).click();
  const grant = page.locator(".grant-panel");
  await expect(grant).toContainText("授权 v1 · 声明 v1");
  await expect(grant).toContainText("当前任务 · 授权 v2");
  await expect(grant).toContainText("撤销后收到回执");
  await grant.getByText("凭证与执行时间").click();
  await expect(grant.getByText(/当时签发的结论 可信/)).toBeVisible();
  await expect(grant.getByText(/执行方报告的执行时间/)).toBeVisible();
  await expect(grant.getByText(/平台收到回执/)).toBeVisible();
  const binding = page.locator(".binding");
  await expect(binding).toContainText("收件顺序无法证明执行发生在撤销之后");
  await expect(binding).toContainText("执行方报告的时间");
  await expect(binding).toContainText("该申请存在回执冲突");
  await expect(binding).toContainText("执行依据已核验");
  await expect(binding).toContainText("授权已经撤销");
  console.log(
    "Late receipt, reported time, original grant, conflict and later refusal verified in Chrome",
  );
} finally {
  await browser.close();
}
