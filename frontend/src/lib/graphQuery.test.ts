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
