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
    refetchInterval: ({ state }) => {
      const run = state.data?.run;
      if (state.status !== "success" || !run) return false;
      if (run.state === "RUNNING") return 1200;
      // Results and matching ACKs can arrive after the signed end statement.
      const remaining = run.expiresAt - Date.now();
      // Merchants resend receipts after a restart. Look for them a little longer.
      if (run.possiblyExecuted && remaining > -120000) return 5000;
      if (run.state !== "ENDED" || !(remaining > 0)) return false;
      const waiting = Object.values(run.callStates).some((call) =>
        ["PENDING", "UNREPORTED", "UNCONFIRMED"].includes(call),
      );
      return waiting ? Math.min(1200, remaining) : false;
    },
  });
}
