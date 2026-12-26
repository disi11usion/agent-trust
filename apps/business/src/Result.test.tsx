import { renderToStaticMarkup } from "react-dom/server";
import { MemoryRouter } from "react-router";
import { expect, test } from "vitest";
import type { View } from "../../shared/src/model";
import { Result } from "./Result";
import type { Task } from "./useTask";

test("the active grant determines the request, receipts and comparison inputs", () => {
  const view = {
    taskId: "task",
    version: 2,
    state: "ENDED",
    originalRequest: "第一版预算500元",
    events: [
      { id: "q1", eventType: "ROOT", originalRequest: "第一版预算500元" },
      {
        id: "a",
        eventType: "RETURN",
        action: "SEARCH",
        authorizationVersion: 1,
        content: { merchantId: "A", amountMinor: "42000" },
      },
      {
        id: "old",
        eventType: "EXEC_RESULT",
        action: "EXEC_ORDER",
        authorizationVersion: 1,
        content: { productId: "KB-OLD" },
      },
      { id: "q2", eventType: "REQUEST", originalRequest: "第二版预算600元" },
      { id: "g2", eventType: "AUTHORIZE", authorizationVersion: 2 },
      {
        id: "b",
        eventType: "RETURN",
        action: "SEARCH",
        authorizationVersion: 2,
        content: { merchantId: "B", amountMinor: "51000" },
      },
      {
        id: "c",
        selected: "b",
        eventType: "RETURN",
        action: "COMPARE",
        authorizationVersion: 2,
        content: { amountMinor: "51000" },
      },
      {
        id: "r",
        eventType: "EXEC_RESULT",
        action: "EXEC_ORDER",
        authorizationVersion: 2,
        content: { merchantId: "B", amountMinor: "51000" },
      },
    ],
    authorizationHistory: [
      { authorizationVersion: 1 },
      {
        authorizationVersion: 2,
        authorizationEventId: "g2",
        userRequestEventId: "q2",
        eventIds: ["g2", "b", "c", "r"],
        unused: [],
      },
    ],
    unused: [],
    proposals: [],
    declarations: [],
  } as unknown as View;
  const markup = renderToStaticMarkup(
    <MemoryRouter>
      <Result view={view} task={{} as Task} />
    </MemoryRouter>,
  );
  expect(markup).toContain("第二版预算600元");
  expect(markup).toContain("510 元");
  expect(markup).toContain("已选");
  expect(markup).not.toMatch(/演示判断|选的就是最低价|最早时段/);
  expect(markup).not.toMatch(/第一版预算|KB-OLD|420 元|没有选最低价/);
});

test("unexecuted orders link to the signed verdict or fall back to the request", () => {
  const proposal = {
    action: "CREATE_ORDER",
    executed: false,
    canConfirm: false,
    currentAssessment: { value: "DEVIATION", reasonCode: "EXPIRED" },
  };
  const view = {
    taskId: "task",
    state: "ENDED",
    version: 1,
    events: [
      { id: "q", eventType: "ROOT", originalRequest: "购买键盘" },
      { id: "g", eventType: "AUTHORIZE" },
    ],
    declarations: [],
    authorizationHistory: [
      {
        authorizationVersion: 1,
        authorizationEventId: "g",
        userRequestEventId: "q",
        eventIds: ["g"],
        unused: [],
      },
    ],
    proposals: [
      {
        ...proposal,
        id: "order",
        latestVerdictEventId: "verdict",
        latestSignedAssessment: {
          value: "DEVIATION",
          reasonCode: "EXECUTION_LIMIT",
        },
      },
      { ...proposal, id: "no-verdict" },
    ],
  } as unknown as View;
  const markup = renderToStaticMarkup(
    <MemoryRouter>
      <Result view={view} task={{} as Task} />
    </MemoryRouter>,
  );
  expect(markup).toContain(
    '下单申请 · 未通过 · 超出你授权的执行次数 <a href="/api/handoff?task=task&amp;event=verdict"',
  );
  expect(markup).toContain(
    '下单申请 <a href="/api/handoff?task=task&amp;event=no-verdict"',
  );
  expect(markup).not.toContain("&amp;event=order");
});
