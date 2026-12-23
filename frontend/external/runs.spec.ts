import { expect, test, type Page } from "@playwright/test";
import { Buffer } from "node:buffer";

function child(name: string) {
  const pid = Number(process.env[name]);
  if (!Number.isSafeInteger(pid) || pid <= 1)
    throw Error("Expected fixture process " + name);
  return pid;
}

const planner = child("E57_PLANNER_PID");
const orchestrator = child("E57_ORCHESTRATOR_PID");
const status = (page: Page) => page.getByRole("status", { name: "编排进度" });

async function proposal(page: Page, approval = false) {
  await page.goto("/");
  if (approval) {
    await page.locator(".scenario-picker .select__trigger").click();
    await page.getByRole("option", { name: /合理就行/ }).click();
  }
  await page.getByText("生成授权摘要").click();
  await expect(page.getByText("确认授权并运行")).toBeEnabled();
}

async function dispatch(page: Page, approve = false) {
  const credential = page.waitForResponse((res) =>
    res.url().endsWith(approve ? "/approve" : "/confirm"),
  );
  const submitted = page.waitForResponse((res) =>
    res.url().endsWith("/run/v1/runs"),
  );
  await page
    .getByRole("button", {
      name: approve ? "补充确认并重验" : "确认授权并运行",
    })
    .press("Enter");
  const mandate = await (await credential).json();
  const response = await submitted;
  expect(response.status()).toBe(202);
  expect(response.request().postDataBuffer()).toEqual(
    Buffer.from(mandate.mandate, "base64"),
  );
}

async function paused(page: Page, act: () => Promise<void>) {
  process.kill(planner, "SIGSTOP");
  try {
    const registered = page.waitForResponse(async (res) => {
      if (!res.url().endsWith("/graph") || !res.ok()) return false;
      const graph = await res.json();
      return (
        graph.run?.state === "RUNNING" &&
        graph.events.some(
          (event: { action: string }) => event.action === "PLAN",
        )
      );
    });
    await dispatch(page);
    await registered;
    await expect(status(page)).toContainText("运行中");
    await act();
  } finally {
    process.kill(planner, "SIGCONT");
  }
}

test("normal run ends with a read-only assessment", async ({ page }) => {
  await proposal(page);
  await dispatch(page);
  await expect(status(page)).toContainText("已结束");
  await expect(status(page)).toContainText("ALLOW");
  await expect(status(page)).toContainText("下一步迁移");
  await expect(page.getByRole("button", { name: /付款/ })).toHaveCount(0);
  await page.getByRole("button", { name: "重建调用链" }).click();
  await expect(page.locator(".decision")).toContainText("ALLOW");
});

test("approval after reload binds v1 and starts v2 on a narrow graphite screen", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await proposal(page, true);
  await page.getByRole("button", { name: "切换至石墨主题" }).click();
  await dispatch(page);
  await expect(status(page)).toContainText("REQUIRE_APPROVAL");
  await page.reload();
  await expect(page.locator(".confirmation.waiting")).toContainText(
    "CNY 486.00",
  );
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  const audit = page.locator(".tool-audit");
  await audit.locator("summary").click();
  await expect(audit).toContainText("商户侧结果以签名回执和对账为准");
  await expect(audit.locator("div")).toHaveCount(3);
  // Drop only the first graph read after approval. All writes hit the real services once.
  const writes: string[] = [];
  page.on("request", (request) => {
    if (request.method() === "POST")
      writes.push(new URL(request.url()).pathname);
  });
  // Simulate one stale projection after v2 ends, then read the real ACK.
  let delayed = false;
  await page.route("**/graph", async (route) => {
    if (delayed) return route.continue();
    const response = await route.fetch();
    const graph = await response.json();
    const run = graph.run;
    if (run?.state !== "ENDED" || run.version !== 2)
      return route.fulfill({ response });
    const id = Object.keys(run.callStates)[0];
    expect(run.callStates[id]).toBe("MATCHED");
    run.callStates[id] = "UNCONFIRMED";
    run.gaps.push("UNCONFIRMED:" + id);
    delayed = true;
    return route.fulfill({ response, json: graph });
  });
  await page.route("**/graph", (route) => route.abort("failed"), { times: 1 });
  await dispatch(page, true);
  await expect(status(page)).toContainText("v2");
  await expect(status(page)).toContainText("已结束");
  await expect(status(page)).toContainText("UNCONFIRMED:");
  await expect(status(page)).not.toContainText("UNCONFIRMED:");
  await expect(status(page)).toContainText("ALLOW");
  await expect(page.getByRole("button", { name: /付款|补充确认/ })).toHaveCount(
    0,
  );
  expect(writes).toEqual([expect.stringMatching(/\/approve$/), "/run/v1/runs"]);
  await expect(audit.locator("div")).toHaveCount(6);
  await page.locator(".event-picker .select__trigger").click();
  await page.getByRole("option", { name: /v1 下单申请/ }).click();
  const review = page.waitForResponse((res) =>
    res.url().endsWith("/trace-report"),
  );
  await page.getByRole("button", { name: "重建调用链" }).click();
  const { report } = await (await review).json();
  const last = report.executionTimeline.at(-1);
  expect(report.current.authorizationVersion).toBe(1);
  expect(last.authorizationVersion).toBe(2);
  await expect(page.locator("#evidence")).toContainText(
    "复验目标 #" + report.current.eventNo,
  );
  await expect(page.locator("#evidence")).toContainText(
    "完整任务快照 · 截至 #" + last.eventNo,
  );
  await expect(page.locator(".decision")).toContainText(
    "完整任务摘要 " + last.historyHash,
  );
});

test("revocation while waiting for the planner survives reload", async ({
  page,
}) => {
  await proposal(page);
  await paused(page, async () => {
    await page.getByRole("button", { name: "撤销授权" }).click();
    await expect(status(page)).toContainText("已撤销");
  });
  await page.reload();
  await expect(status(page)).toContainText("已撤销");
  await expect(page.getByRole("button", { name: /撤销授权|付款/ })).toHaveCount(
    0,
  );
});

// This terminates the disposable orchestrator and must run last.
test("a killed orchestrator leaves verifiable gaps after credential expiry", async ({
  page,
}) => {
  test.setTimeout(100000);
  await proposal(page);
  await paused(page, async () => {
    process.kill(orchestrator, "SIGKILL");
  });
  await expect(status(page)).toContainText("已中断", { timeout: 75000 });
  await expect(status(page)).toContainText("证据缺口");
  await expect(status(page)).toContainText("RUN_END");
  await expect(page.getByRole("button", { name: /付款/ })).toHaveCount(0);
});
