import { layout, project } from "./graph";
import { expect, test } from "vitest";
import {
  approvalCandidate,
  matchesReview,
  type Event,
  type Review,
} from "./model";

const events = ["root", "a", "b", "join"].map((id) => ({ id }) as Event);
const dependencies = [
  ["root", "a"],
  ["root", "b"],
  ["a", "join"],
].map(([upstreamId, eventId]) => ({ upstreamId, eventId, kind: "DATA" }));
const graph = { events, dependencies, decisions: [] };
const review = {
  report: {
    executionTimeline: events,
    fullGraph: dependencies,
    causalNodes: ["root", "a", "join"],
  },
} as Review;
test("causal view excludes abandoned branch and dangling edges", () => {
  const slice = project(graph, review, "因果子图");
  expect(slice.events.map((e) => e.id)).toEqual(["root", "a", "join"]);
  expect(slice.dependencies).toHaveLength(2);
  expect(project(graph, review, "旁支与重试").events.map((e) => e.id)).toEqual([
    "b",
  ]);
});
test("siblings have distinct positions and matching ranks", () => {
  const { nodes } = layout(graph, true);
  expect(nodes[1].y).toBe(nodes[2].y);
  expect(nodes[1].x).not.toBe(nodes[2].x);
  expect(nodes[3].y).toBeGreaterThan(nodes[1].y);
});

test("only an active verified approval binds the reviewed event and hash", () => {
  const waiting = {
    ...review,
    execution: { ...review.execution, status: "WAITING_APPROVAL" },
    report: {
      ...review.report,
      current: {
        ...events[0],
        id: "first",
        schemaVersion: 2,
        action: "CREATE_ORDER",
        authorizationVersion: 1,
        output: { merchantId: "A" },
      },
      requestHash: "hash",
    },
    historicalAssessment: {
      decision: "REQUIRE_APPROVAL",
      reasonCode: "PURCHASE_CONFIRMATION_REQUIRED",
      findings: [],
      firstDeviation: null,
    },
    recordedDecision: {
      decision: "REQUIRE_APPROVAL",
      reasonCode: "PURCHASE_CONFIRMATION_REQUIRED",
    },
    rules: { recorded: "rules-1", current: "rules-1", status: "MATCH" },
    decisionDetailsStatus: "VERIFIED",
    recordedDecisionStatus: "VERIFIED",
    authorizationActiveNow: true,
  } satisfies Review;
  for (const status of ["CHANGED", "UNRECORDED", "UNVERIFIED"] as const)
    expect(
      approvalCandidate({ ...waiting, rules: { ...waiting.rules, status } }),
    ).toBeUndefined();
  expect(
    approvalCandidate({ ...waiting, decisionDetailsStatus: "MISMATCH" }),
  ).toBeUndefined();
  expect(approvalCandidate(waiting)?.confirmation).toEqual({
    version: 2,
    eventId: "first",
    requestHash: "hash",
  });
  expect(
    approvalCandidate({ ...waiting, authorizationActiveNow: false }),
  ).toBeUndefined();
  expect(
    approvalCandidate({ ...waiting, recordedDecisionStatus: "UNVERIFIED" }),
  ).toBeUndefined();
  expect(
    approvalCandidate({
      ...waiting,
      historicalAssessment: {
        ...waiting.historicalAssessment,
        decision: "DENY",
      },
    }),
  ).toBeUndefined();
});

test("full historical graph excludes later versions and decisions", () => {
  const latest = {
    ...graph,
    events: [...events, { id: "future" } as Event],
    decisions: [{ eventId: "future", decision: "ALLOW", reasonCode: "OK" }],
  };
  expect(project(latest, review, "完整执行")).toEqual(graph);
});
test("lineage never invents a DATA edge for a budget", () => {
  const snapshot = {
    report: {
      ...review.report,
      parameterLineage: [{ eventId: "join", sources: [{ eventId: "root" }] }],
    },
  } as Review;
  expect(project(graph, snapshot, "参数血缘").dependencies).toEqual([]);
});

test("calendar lineage follows the actual decision inputs", () => {
  const decision = { eventId: "join", upstreamId: "a", kind: "DECISION" };
  const snapshot = {
    report: {
      ...review.report,
      fullGraph: [decision],
      parameterLineage: [{ eventId: "join", sources: [{ eventId: "a" }] }],
    },
  } as Review;
  expect(project(graph, snapshot, "参数血缘").dependencies).toEqual([decision]);
});

test("a shared connector retains all recorded relations", () => {
  const edge = dependencies[0];
  const snapshot = layout(
    {
      ...graph,
      dependencies: [
        edge,
        { ...edge, kind: "DECISION" },
        { ...edge, kind: "INVOCATION" },
      ],
    },
    true,
  );
  expect(snapshot.links).toHaveLength(1);
  expect(snapshot.links[0].kinds).toEqual(["DATA", "DECISION", "INVOCATION"]);
  expect(snapshot.links[0].kind).toBe("DATA");
});

test("the task, target and nested event must all match the selection", () => {
  const snapshot = {
    ...review,
    report: {
      ...review.report,
      taskId: "task",
      currentEventId: "join",
      current: events[3],
    },
  };
  expect(matchesReview(snapshot, "task", "join")).toBe(true);
  expect(matchesReview(snapshot, "other", "join")).toBe(false);
  expect(matchesReview(snapshot, "task", "a")).toBe(false);
  expect(
    matchesReview(
      { ...snapshot, report: { ...snapshot.report, current: events[1] } },
      "task",
      "join",
    ),
  ).toBe(false);
});
