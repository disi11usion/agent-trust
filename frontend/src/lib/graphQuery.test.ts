import type { Run } from "./run";
import type { Graph } from "./model";
import { QueryClient } from "@tanstack/react-query";
import { afterEach, expect, test, vi } from "vitest";
import { graphQuery } from "./graphQuery";

afterEach(() => vi.unstubAllGlobals());

function load() {
  return new QueryClient().fetchQuery({ ...graphQuery("task"), retryDelay: 0 });
}

test("a transient read failure after issuing a mandate retries only the graph GET", async () => {
  const run = { version: 2, state: "RUNNING" };
  const fetch = vi
    .fn()
    .mockRejectedValueOnce(new TypeError("offline"))
    .mockResolvedValueOnce(Response.json({ run }));
  vi.stubGlobal("fetch", fetch);
  await expect(load()).resolves.toEqual({ run });
  expect(fetch.mock.calls).toEqual([
    ["/api/tasks/task/graph", {}],
    ["/api/tasks/task/graph", {}],
  ]);
});

test.each([
  [503, 3],
  [403, 1],
  [429, 1],
])("bounds graph retries on %i", async (status, count) => {
  const fetch = vi.fn(async () => Response.json({}, { status }));
  vi.stubGlobal("fetch", fetch);
  await expect(load()).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(count);
});

function interval(
  state: Run["state"],
  call: string,
  expiresAt = Date.now() + 60000,
) {
  const client = new QueryClient();
  const options = graphQuery("task");
  const query = client
    .getQueryCache()
    .build<Graph, Error, Graph, (string | undefined)[]>(client, options);
  const run: Run = {
    state,
    expiresAt,
    callStates: { first: "MATCHED", last: call },
    version: 1,
    outcome: null,
    reason: null,
    gaps: [],
    requestId: null,
    requestHash: null,
    assessment: null,
  };
  query.setData({ run, events: [], dependencies: [], decisions: [] });
  if (typeof options.refetchInterval !== "function")
    throw Error("Expected graph polling");
  return options.refetchInterval(query);
}

test.each(["PENDING", "UNCONFIRMED", "UNREPORTED"])(
  "an ended run polls for %s only within the original mandate window",
  (call) => {
    expect(interval("ENDED", call)).toBe(1200);
    expect(interval("ENDED", call, Date.now())).toBe(false);
    expect(interval("ENDED", call, Date.now() - 1)).toBe(false);
  },
);

test("only recoverable gaps keep an ended run polling", () => {
  for (const call of ["MATCHED", "UNKNOWN", "MISMATCH"])
    expect(interval("ENDED", call)).toBe(false);
  expect(interval("REVOKED", "PENDING")).toBe(false);
  expect(interval("INTERRUPTED", "UNCONFIRMED")).toBe(false);
  expect(interval("RUNNING", "MATCHED")).toBe(1200);
});
