import { expect, test } from "vitest";
import {
  approvalCandidate,
  layout,
  project,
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
    report: {
      ...review.report,
      current: {
        ...events[0],
        id: "first",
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
    recordedDecisionStatus: "VERIFIED",
    authorizationActiveNow: true,
  } satisfies Review;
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
