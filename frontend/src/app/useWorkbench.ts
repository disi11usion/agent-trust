import { useEffect, useState } from "react";
import type { Jump } from "../features/trace/ForwardSources";
import { useTraceSelection } from "./useTraceSelection";
import type { TraceAction } from "../features/trace/TraceToolbar";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  awaitingApproval,
  externalApproval,
  runLabels,
  submitMandate,
  type Issued,
} from "../lib/run";
import {
  approvalCandidate,
  isTraceTarget,
  matchesReview,
  type Review,
  type Task,
  type Graph,
} from "../lib/model";
import { api } from "../lib/api";
import { defaultDraft, requestText } from "../features/setup/draft";

// A public example can only preselect a scenario. Authorization still requires a click.
function exampleScenario() {
  if (import.meta.env.MODE !== "demo") return undefined;
  switch (window.location.hash) {
    case "#standard":
      return "STANDARD";
    case "#wrong":
      return "WRONG_CHOICE";
    case "#omission":
      return "OMIT_B";
  }
}

export function useWorkbench() {
  const client = useQueryClient();
  const [example, setExample] = useState(exampleScenario);
  useEffect(() => {
    if (example)
      window.history.replaceState(null, "", window.location.pathname);
  }, [example]);
  const [active, setActive] = useState<string>();
  const [creating, create] = useState(!!example);
  const [scenario, setScenario] = useState("STANDARD");
  const [draft, setDraft] = useState(defaultDraft);
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<Task[]>("/tasks"),
  });
  const task = tasks.data?.find((t) => t.id === active) ?? tasks.data?.[0];
  const graph = useQuery({
    queryKey: ["graph", task?.id],
    enabled: !!task,
    queryFn: () => api<Graph>("/tasks/" + task!.id + "/graph"),
    refetchInterval: ({ state }) =>
      state.data?.run?.state === "RUNNING" ? 1200 : false,
  });
  const run = graph.data?.run;
  const external = !!run || graph.data?.events[0]?.output.flow === "external";
  const selection = useTraceSelection(task, graph.data);
  const { target, current, review, requests, committed, reset, reconstruct } =
    selection;
  const candidate = useQuery({
    queryKey: ["approval", task?.id, run?.requestId],
    enabled:
      !!run &&
      awaitingApproval(run) &&
      current?.id === run.requestId &&
      !review,
    queryFn: async () => {
      const result = await api<Review>(
        "/events/" + run!.requestId + "/trace-report",
      );
      if (!matchesReview(result, task!.id, run!.requestId!))
        throw Error("申请与重建报告不匹配。");
      return result;
    },
  });
  const approval = run
    ? current?.id === run.requestId
      ? externalApproval(run, review ?? candidate.data)
      : undefined
    : task?.status === "WAITING_APPROVAL"
      ? approvalCandidate(review)
      : undefined;
  // Submit the approved snapshot or version only. The server reconstructs executable parameters.
  const operation = useMutation({
    mutationFn: async (action: "new" | "confirm" | TraceAction | Jump) => {
      if (action === "new") {
        const proposal = await api<{ task: Task }>("/tasks", {
          originalRequest: requestText(draft),
          domain: draft.domain,
        });
        await tasks.refetch({ throwOnError: true });
        setActive(proposal.task.id);
        setScenario(
          example &&
            draft.domain === defaultDraft.domain &&
            draft.mode === defaultDraft.mode &&
            draft.count === "三"
            ? example
            : "STANDARD",
        );
        setExample(undefined);
        create(false);
        reset();
        return;
      }
      if (!task) throw Error("当前任务不存在，请刷新数据。");
      if (typeof action === "object") {
        reset(action.request);
        return reconstruct(task.id, action.request, action.source);
      }
      if (action === "rebuild") {
        return reconstruct(task.id, current!.id);
      }
      const path =
        action === "execute"
          ? "/events/" + current!.id + "/execute"
          : "/tasks/" + task.id + "/" + action;
      const result = await api<Issued>(
        path,
        action === "confirm"
          ? { version: graph.data!.proposal!.version, inputs: scenario }
          : action === "approve"
            ? approval!.confirmation
            : action === "revoke"
              ? { version: run?.version ?? current!.authorizationVersion }
              : {},
      );
      reset();
      if (external) {
        try {
          if (action === "confirm" || action === "approve")
            await submitMandate(
              result,
              task.id,
              action === "confirm"
                ? graph.data!.proposal!.version
                : approval!.confirmation.version,
            );
        } finally {
          // Confirmation is already committed, even if submission was interrupted.
          await Promise.all([graph.refetch(), tasks.refetch()]);
        }
        return;
      }
      // Refresh both sources before reconstructing the newest committed target.
      const [{ data }] = await Promise.all([
        graph.refetch({ throwOnError: true }),
        tasks.refetch({ throwOnError: true }),
      ]);
      const last = data?.events.filter(isTraceTarget).at(-1);
      if (last) await reconstruct(task.id, last.id);
    },
  });
  const busy = operation.isPending;
  const error =
    operation.error ?? tasks.error ?? graph.error ?? candidate.error;
  const pending = !run && task?.status === "PENDING_CONFIRMATION";
  function navigate(id?: string) {
    setExample(undefined);
    if (id) setActive(id);
    setScenario("STANDARD");
    create(!id);
    reset();
    operation.reset();
  }

  function refresh() {
    reset(target);
    operation.reset();
    void tasks.refetch();
    if (task) void graph.refetch();
    if (candidate.isEnabled) void candidate.refetch();
  }

  const send = operation.mutate;
  const toolbar =
    task && !creating && !pending
      ? {
          task,
          graph: graph.data,
          requests,
          current,
          review,
          committed,
          approval,
          busy,
          rebuilding: busy && operation.variables === "rebuild",
          send,
          reset,
        }
      : undefined;
  return {
    shell: {
      tasks:
        tasks.data?.map((t) => {
          const cached = client.getQueryData<Graph>(["graph", t.id])?.run;
          return cached ? { ...t, status: runLabels[cached.state] } : t;
        }) ?? [],
      current: creating ? undefined : task?.id,
      busy,
      navigate,
      verifiedAction: committed?.action,
    },
    setup: {
      task: !creating && pending ? task : undefined,
      proposal: !creating ? graph.data?.proposal : null,
      external: !creating && external,
      busy: busy || (pending && !creating && !graph.data?.proposal),
      draft,
      setDraft,
      scenario,
      setScenario,
      send,
    },
    loading: tasks.isPending || (pending && !creating && graph.isPending),
    error,
    refresh,
    selection,
    toolbar,
  };
}
