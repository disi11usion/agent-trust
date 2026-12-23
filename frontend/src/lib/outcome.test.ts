import { expect, test } from "vitest";
import type { Event, Graph } from "./model";
import { layout } from "./graph";
import { outcome } from "./outcome";
import { payable, type Assessment, type Execution, type Run } from "./run";

const allow = {
  decision: "ALLOW",
  reasonCode: "VERIFIED",
  firstDeviation: null,
  findings: [],
} as Assessment;
const deny = (reasonCode: string) => ({
  ...allow,
  decision: "DENY",
  reasonCode,
});
const execution = (
  action: string,
  state: Execution["state"],
  extra: Partial<Execution> = {},
) => ({ requestId: action, action, state, ...extra }) as Execution;
const events = [
  { id: "grant", eventType: "AUTHORIZE", output: { maximumBudget: "50000" } },
  ...["CREATE_ORDER", "PAY", "BOOK_MEETING"].map((action) => ({
    id: action,
    eventType: "EXEC_REQ",
    action,
    authorizationVersion: 1,
    output:
      action === "BOOK_MEETING"
        ? {}
        : { merchantId: "A", amountMinor: "48600" },
  })),
] as unknown as Event[];

function graph(run: Partial<Run>, integrity = true): Graph {
  return {
    events,
    dependencies: [],
    decisions: [],
    integrity: { trusted: integrity, unverifiedSegments: ["SIGNATURE:2"] },
    run: {
      version: 1,
      state: "ENDED",
      outcome: "COMPLETED",
      gaps: [],
      requestId: "CREATE_ORDER",
      assessment: allow,
      executions: [],
      ...run,
    } as Run,
  };
}
const ordered = execution("CREATE_ORDER", "EXECUTED");

test.each([
  ["已付款", { executions: [ordered, execution("PAY", "EXECUTED")] }],
  ["已预订", { executions: [execution("BOOK_MEETING", "EXECUTED")] }],
  ["待付款", { executions: [ordered], paymentAssessment: allow }],
  ["已下单", { executions: [ordered] }],
  [
    "付款已拦截",
    { executions: [ordered], paymentAssessment: deny("PAYEE_CHANGED") },
  ],
  ["已拦截", { assessment: deny("NOT_LOWEST") }],
  ["未执行", {}],
  ["运行中", { state: "RUNNING", possiblyExecuted: true }],
  ["等待回执", { possiblyExecuted: true }],
  ["等待回执", { state: "REVOKED", possiblyExecuted: true }],
  ["已撤销", { state: "REVOKED", executions: [ordered] }],
  ["已中断", { state: "INTERRUPTED" }],
  ["回执不符", { executions: [ordered, execution("PAY", "MISMATCH")] }],
  ["未完成", { assessment: null, outcome: "FAILED", reason: "NO_COMMON_SLOT" }],
] as [string, Partial<Run>][])("reports %s", (label, run) => {
  expect(outcome(graph(run))?.label).toBe(label);
});

test("an orchestrator statement alone never counts as an execution", () => {
  expect(outcome(graph({ outcome: "COMPLETED" }))?.tone).not.toBe("good");
});

test("an untrusted chain hides every result, even without a derived run", () => {
  const paid = graph({ executions: [execution("PAY", "EXECUTED")] }, false);
  for (const damaged of [paid, { ...paid, run: undefined }])
    expect(outcome(damaged)).toMatchObject({
      label: "证据不可信",
      codes: ["SIGNATURE:2"],
    });
});

test("older tasks without a run keep their existing presentation", () => {
  expect(outcome({ ...graph({}), run: undefined })).toBeUndefined();
});

test("a refused budget and payee name the recorded values", () => {
  const over = graph({ assessment: deny("INVALID_DELEGATION") });
  over.events = over.events.map((e) =>
    e.id === "grant" ? { ...e, output: { maximumBudget: "40000" } } : e,
  );
  expect(outcome(over)?.detail).toBe(
    "最低总价 486.00 元，超过 400.00 元的预算。",
  );
  const changed = {
    ...deny("UNVERIFIED_payee"),
    findings: [{ code: "PAYEE_CHANGED", expected: "A", actual: "B" }],
  } as unknown as Assessment;
  expect(
    outcome(graph({ executions: [ordered], paymentAssessment: changed }))
      ?.detail,
  ).toContain("订单的商户是 A，付款申请的收款方却是 B");
});

test("an execution from an older authorization is not the current result", () => {
  const next = graph({ version: 2, executions: [ordered] });
  expect(outcome(next)?.label).toBe("未执行");
});

test("only an unpaid request that passed its assessment can be paid", () => {
  const ready = {
    paymentRequestId: "PAY",
    paymentAssessment: allow,
    executions: [ordered, execution("PAY", "PROPOSED")],
  };
  expect(payable(graph(ready).run!)).toBe("PAY");
  for (const blocked of [
    { state: "RUNNING" },
    { state: "REVOKED" },
    { paymentAssessment: deny("PAYEE_CHANGED") },
    { executions: [ordered, execution("PAY", "EXECUTED")] },
    { executions: [execution("CREATE_ORDER", "MISMATCH")] },
  ] as Partial<Run>[])
    expect(payable(graph({ ...ready, ...blocked }).run!)).toBeUndefined();
});

test("an acknowledgement folds into the call it closes", () => {
  const events = [
    { id: "accept", eventType: "ACCEPT", delegationId: "call" },
    { id: "ack", eventType: "ACK" },
  ] as Event[];
  const dependencies = [
    { eventId: "ack", upstreamId: "accept", kind: "INVOCATION" },
  ] as Graph["dependencies"];
  const nodes = (expanded: boolean) =>
    layout({ events, dependencies, decisions: [] }, expanded).nodes;
  expect(nodes(false)).toHaveLength(1);
  expect(nodes(true)).toHaveLength(2);
});
