import { expect, test } from "@playwright/test";
import type { EventReport, View } from "../shared/src/model";
import { choose, deliver, fits } from "./pages";

test("two paid rounds keep grant edges, the old quote and the selected detail", async ({
  page,
}) => {
  test.setTimeout(65000);
  await choose(page, false, "漏用低价");
  await page.getByText("确认授权并运行").click();
  await page.getByRole("button", { name: "确认付款" }).click();
  await expect(page.locator('[data-kind="EXEC_RESULT"]')).toHaveCount(2);
  const task = page.url(),
    path = "/api/tasks/" + task.split("/").at(-1);
  const read = async () =>
    (await (await page.request.get(path + "/intent-view")).json()) as View;
  const old = await read();
  const first = old.authorizationHistory[0];
  const receipt = first.receiptEventIds.at(-1)!;
  const quote = old.events.find(
    (e) => first.unused.includes(e.id) && e.content?.amountMinor === "45900",
  )!;
  expect(quote.agentId).toBe("SearchAgent-B");
  await page.getByText("查看全部证据").click();
  const full = page.locator(
    '.diagram .react-flow__node[data-id="' + quote.id + '"]',
  );
  await expect(full).toBeVisible();
  const taskView = page.url();
  await full.press("Enter");
  await expect(page.getByLabel("追溯起点")).toHaveValue(quote.id);
  await expect(page.locator(".origin")).toContainText("询价 B");
  await page.goBack();
  await expect(page).toHaveURL(taskView);
  await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
  const graph = page.locator(".backward");
  const node = (id: string) =>
    graph.locator('.react-flow__node[data-id="' + id + '"]');
  const edge = (a: string, b: string) =>
    graph.locator('.react-flow__edge[data-id="' + a + b + '"]');
  const branch = page.getByRole("button", { name: /旁支证据/ });
  const report = async (id: string) =>
    (await (
      await page.request.get(
        new URL("/trace-api/events/" + id + "/trace-report", page.url()).href,
      )
    ).json()) as EventReport;
  const verifyOld = async () => {
    await expect(node(quote.id)).toContainText(/未引用.*459 元/);
    await expect(node(receipt)).toHaveClass(/origin/);
    await expect(node(first.authorizationEventId)).toContainText("第 1 版");
    await expect(page.locator(".grant-panel")).toContainText("授权 v1");
  };
  await verifyOld();
  const original = page.url();
  const before = await report(receipt);
  await deliver(
    page,
    path + "/requests",
    { originalRequest: old.originalRequest.replace("500", "600") },
    200,
  );
  const next = (await read()).declarations.at(-1)!;
  await deliver(
    page,
    path + "/confirm",
    { version: next.declaration.version, declarationDigest: next.digest },
    202,
  );
  await expect.poll(async () => (await read()).state).toBe("ENDED");
  await page.goto(task);
  await page.getByRole("button", { name: "确认付款" }).click();
  await expect
    .poll(
      async () => (await read()).authorizationHistory[1].receiptEventIds.length,
    )
    .toBe(2);
  const current = await read(),
    second = current.authorizationHistory[1];
  const paid = second.receiptEventIds.at(-1)!;
  const byId = (id: string) => current.events.find((e) => e.id === id)!;
  expect(byId(paid).content?.amountMinor).toBe(
    byId(receipt).content?.amountMinor,
  );
  expect(byId(paid).content?.payee).toBe(byId(receipt).content?.payee);
  expect(byId(paid).executionBinding!.verdictEventId).not.toBe(
    byId(receipt).executionBinding!.verdictEventId,
  );
  await page.goto(original);
  await verifyOld();
  const after = await report(receipt);
  expect(after.backwardTrace.ancestorEventIds).toEqual(
    before.backwardTrace.ancestorEventIds,
  );
  expect(after.backwardTrace.ancestorEventIds).not.toContain(quote.id);
  expect(after.authorizationContext.verdictEventId).toBe(
    before.authorizationContext.verdictEventId,
  );
  expect(
    after.backwardTrace.relations.filter(
      (e) => e.source === quote.id && e.kind === "UNUSED",
    ),
  ).toEqual([]);
  await branch.click();
  await verifyOld();
  await expect(node(second.authorizationEventId)).toHaveClass(/branch/);
  await page.reload();
  await verifyOld();
  await page.getByLabel("追溯起点").selectOption(paid);
  await page.getByRole("button", { name: "展开 3 步" }).click();
  const v2 = await report(paid);
  const run = v2.authorizationContext.mandateEventId!;
  const basis = byId(paid).executionBinding!.verdictEventId;
  const initial = current.events.find(
    (e) => e.effectiveAuthorizationVersion === 2 && e.eventType === "RETURN",
  )!;
  const verifyNew = async () => {
    await expect(page.locator(".grant-panel")).toContainText("授权 v2");
    await expect(node(second.authorizationEventId)).toContainText("第 2 版");
    await expect(edge(second.authorizationEventId, initial.id)).toHaveClass(
      /grant/,
    );
    await expect(edge(first.authorizationEventId, initial.id)).toHaveCount(0);
    await expect(edge(run, basis)).toHaveClass(/grant/);
    await expect(edge(basis, paid)).toHaveClass(/basis/);
    await expect(node(paid)).toHaveClass(/origin/);
  };
  await verifyNew();
  await branch.press("Enter");
  await verifyNew();
  await expect(node(first.authorizationEventId)).toHaveClass(/branch/);
  const canvas = await graph.locator(".react-flow__viewport").elementHandle();
  await node(first.authorizationEventId).press("Enter");
  await expect(page.getByLabel("追溯起点")).toHaveValue(
    first.authorizationEventId,
  );
  await expect(page.getByLabel("查看事件")).toHaveValue(
    first.authorizationEventId,
  );
  await expect(node(first.authorizationEventId)).toHaveClass(/origin/);
  expect(await canvas!.evaluate((el) => el.isConnected)).toBe(true);
  await page.reload();
  await expect(node(first.authorizationEventId)).toHaveClass(/origin/);
  await expect(branch).toHaveAttribute("aria-pressed", "true");
  await node(second.authorizationEventId).click();
  await expect(page.getByLabel("追溯起点")).toHaveValue(
    second.authorizationEventId,
  );
  await expect(page.locator("#trace-detail")).toContainText("第 2 版");
  await expect(node(quote.id)).not.toHaveClass(/unused/);
  await expect(branch).toHaveAttribute("aria-pressed", "true");
  await page.getByText(/回到关键执行点/).click();
  await verifyNew();
  for (const name of ["详细", "简略"]) {
    await page.getByRole("button", { name, exact: true }).click();
    await verifyNew();
  }
  await branch.click();
  await page.getByRole("button", { name: "展开 3 步" }).click();
  await verifyNew();
  await fits(page);
  console.log(
    "v1, v2 grants / first v2 result / old quote / paid",
    ...[
      first.authorizationEventId,
      second.authorizationEventId,
      initial.id,
      quote.id,
      paid,
    ].map((id) => byId(id).eventNo),
  );
});
