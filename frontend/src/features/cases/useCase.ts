import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { api } from "../../lib/api";
import { graphQuery } from "../../lib/graphQuery";
import type { Proposal, Task } from "../../lib/model";
import { payable, submitMandate, type Issued } from "../../lib/run";
import { ACTIONS, BUDGET, REQUEST, cases, type CaseKey } from "./cases";

export function useCase(key: CaseKey, id?: string) {
  const client = useQueryClient();
  const go = useNavigate();
  const graph = useQuery(graphQuery(id));
  const run = graph.data?.run;

  const start = useMutation({
    mutationFn: async () => {
      const { task, version, intent, actions } = await api<
        Proposal & { task: Task }
      >("/tasks", { originalRequest: REQUEST, domain: "procurement-v1" });
      void client.invalidateQueries({ queryKey: ["tasks"] });
      // The user agreed to the scope printed on the page, so nothing else may be confirmed.
      if (
        intent.limits?.maxBudgetMinor !== BUDGET ||
        actions.join() !== ACTIONS
      )
        throw Error("平台给出的授权范围与页面不一致，已停止运行。");
      const issued = await api<Issued>(`/tasks/${task.id}/confirm`, {
        version,
        inputs: cases[key].scenario,
      });
      await go(`/cases/${key}/${task.id}`, { state: { play: true } });
      try {
        await submitMandate(issued, task.id, version);
      } finally {
        await client.invalidateQueries({ queryKey: ["graph", task.id] });
        void client.invalidateQueries({ queryKey: ["tasks"] });
      }
    },
  });
  const pay = useMutation({
    mutationFn: async () => {
      const issued = await api<Issued>(`/events/${payable(run!)}/execute`, {});
      try {
        // A payment that already has a receipt returns no credential to submit.
        if (issued.mandate) await submitMandate(issued, id!, run!.version);
      } finally {
        await graph.refetch();
        void client.invalidateQueries({ queryKey: ["tasks"] });
      }
    },
  });
  return {
    graph: graph.data,
    running: !run || run.state === "RUNNING",
    // A damaged chain may still carry an old assessment. Never offer a payment on it.
    payment:
      run && graph.data?.integrity?.trusted !== false
        ? payable(run)
        : undefined,
    start,
    pay,
    error: start.error ?? pay.error ?? graph.error,
    refresh: () => {
      start.reset();
      pay.reset();
      void graph.refetch();
    },
  };
}
