import { expect, test } from "vitest";
import type { Event, Graph } from "../../lib/model";
import type { Run } from "../../lib/run";
import { calls } from "./calls";
import { story } from "./story";
import { verdict } from "./verdict";

const event = (
  eventNo: number,
  agentId: string,
  type: string,
  output: Record<string, string> = {},
) => {
  const [eventType, action] = type.split(" ");
  return {
    id: "e" + eventNo,
    eventNo,
    agentId,
    eventType,
    action,
    output,
    input: {},
    attemptId: agentId,
  } as unknown as Event;
};
const quote = (n: number, merchantId: string, amountMinor: string) =>
  event(n, "SearchAgent-" + merchantId, "RETURN SEARCH", {
    merchantId,
    amountMinor,
  });
const compared = event(9, "ComparisonAgent", "DECISION COMPARE", {
  merchantId: "A",
  amountMinor: "48600",
});
const run = {
  state: "ENDED",
  gaps: [],
  callStates: {},
  executions: [],
  assessment: {
    decision: "DENY",
    reasonCode: "OMITTED_QUOTE",
    firstDeviation: "e9",
    findings: [],
  },
} as unknown as Run;
const graph = (change: Partial<Graph> = {}): Graph => ({
  events: [quote(5, "A", "48600"), quote(6, "B", "45900"), compared],
  dependencies: [{ eventId: "e9", upstreamId: "e5", kind: "DECISION" }],
  decisions: [],
  run,
  ...change,
});

test("the comparison lists only quotes recorded as its inputs", () => {
  const step = story(graph()).at(-1)!;
  expect(step.text).toBe("用了 A 的报价，选了 A 家 486 元");
  expect(step.inputs).toEqual(["A"]);
  expect(step.bad).toBe(true);
});

test("events without a sentence are skipped instead of guessed", () => {
  const unknown = event(1, "Orchestrator", "ACK SEARCH");
  expect(story(graph({ events: [unknown] }))).toEqual([]);
});

test("a call without a report or receipt is never shown as matched", () => {
  const events = [
    event(1, "SearchAgent-A", "ACCEPT SEARCH"),
    event(2, "Merchant", "ACCEPT EXEC_ORDER"),
  ];
  const rows = calls(
    graph({
      events,
      run: { ...run, callStates: { "SearchAgent-A": "UNREPORTED" } },
    }),
  );
  expect(rows.map((r) => r.state.label)).toEqual(["缺结果", "等待回执"]);
});

test("case wording needs the expected reason and a trusted, settled run", () => {
  expect(verdict("omit", graph()).expected).toBe(true);
  expect(verdict("missing", graph()).expected).toBe(false);
  expect(verdict("normal", graph()).expected).toBe(false);
  for (const change of [
    { integrity: { trusted: false, unverifiedSegments: ["HASH"] } },
    { run: { ...run, state: "REVOKED" as const } },
    { run: { ...run, possiblyExecuted: true } },
    { run: undefined },
  ])
    expect(verdict("omit", graph(change)).expected).toBe(false);
});
