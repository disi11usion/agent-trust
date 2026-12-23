import { queryOptions } from "@tanstack/react-query";
import { api, ServerError } from "./api";
import type { Graph } from "./model";

export function graphQuery(taskId?: string) {
  return queryOptions({
    queryKey: ["graph", taskId],
    enabled: !!taskId,
    queryFn: () => api<Graph>("/tasks/" + taskId + "/graph"),
    // The first read after dispatch may fail before RUNNING is in the cache.
    retry: (failures, error) =>
      failures < 2 &&
      (error instanceof ServerError || error instanceof TypeError),
    retryDelay: (failures) => 300 * (failures + 1),
    refetchInterval: ({ state }) =>
      state.status === "success" && state.data?.run?.state === "RUNNING"
        ? 1200
        : false,
  });
}
