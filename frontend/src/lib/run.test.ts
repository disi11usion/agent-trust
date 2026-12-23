import { afterEach, expect, test, vi } from "vitest";
import type { Review } from "./model";
import { externalApproval, submitMandate, type Run } from "./run";

afterEach(() => vi.unstubAllGlobals());

const bytes = new TextEncoder().encode(' { "内容": "签名原文" }\n');
const issued = {
  taskId: "task",
  version: 1,
  expiresAt: Date.now() + 60000,
  mandate: btoa(String.fromCharCode(...bytes)),
};

test("sends the original envelope exactly once without credentials or redirects", async () => {
  const send = vi
    .fn()
    .mockResolvedValue(Response.json({ accepted: true }, { status: 202 }));
  vi.stubGlobal("fetch", send);
  await submitMandate(issued, "task", 1);
  expect(send).toHaveBeenCalledExactlyOnceWith(
    "/run/v1/runs",
    expect.objectContaining({
      method: "POST",
      credentials: "omit",
      redirect: "error",
      headers: { "Content-Type": "application/json" },
      body: bytes,
    }),
  );
});

test("rejects cross-task, cross-version and empty mandates without dispatch", async () => {
  const send = vi.fn();
  vi.stubGlobal("fetch", send);
  for (const invalid of [{ taskId: "other" }, { version: 2 }, { mandate: "" }])
    await expect(
      submitMandate({ ...issued, ...invalid }, "task", 1),
    ).rejects.toThrow();
  expect(send).not.toHaveBeenCalled();
});

test.each([
  [200, true],
  [202, false],
  [429, false],
  [500, false],
] as const)("never falls back after %i", async (status, accepted) => {
  const send = vi
    .fn()
    .mockResolvedValue(Response.json({ accepted }, { status }));
  vi.stubGlobal("fetch", send);
  await expect(submitMandate(issued, "task", 1)).rejects.toThrow();
  expect(send).toHaveBeenCalledTimes(1);
});

test("only a completed v1 run matching the live reconstructed request can be approved", () => {
  const run = {
    version: 1,
    state: "ENDED",
    outcome: "COMPLETED",
    requestId: "first",
    requestHash: "hash",
    assessment: { decision: "REQUIRE_APPROVAL" },
  } as Run;
  const review = {
    report: {
      currentEventId: "first",
      current: {
        id: "first",
        eventType: "EXEC_REQ",
        action: "CREATE_ORDER",
        authorizationVersion: 1,
        schemaVersion: 3,
        output: {},
      },
      requestHash: "hash",
      businessCompleteness: true,
    },
    historicalAssessment: run.assessment,
    authorizationActiveNow: true,
  } as Review;
  expect(externalApproval(run, review)?.confirmation).toEqual({
    version: 2,
    eventId: "first",
    requestHash: "hash",
  });
  for (const invalid of [
    { version: 2 },
    { state: "RUNNING" },
    { state: "REVOKED" },
    { state: "INTERRUPTED" },
    { outcome: "FAILED" },
    { assessment: null },
    { requestId: "other" },
    { requestHash: "other" },
  ] as const)
    expect(externalApproval({ ...run, ...invalid }, review)).toBeUndefined();
  expect(
    externalApproval(run, { ...review, authorizationActiveNow: false }),
  ).toBeUndefined();
});
