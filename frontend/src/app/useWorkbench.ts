import { useEffect, useState } from "react";
import { useNavigate, useParams } from "react-router";
import type { Jump } from "../features/trace/ForwardSources";
import { useTraceSelection } from "./useTraceSelection";
import type { TraceAction } from "../features/trace/TraceToolbar";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  awaitingApproval,
  externalApproval,
  payable,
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
import { graphQuery } from "../lib/graphQuery";
import { outcome } from "../lib/outcome";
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
  const { id } = useParams();
  const go = useNavigate();
  const [example, setExample] = useState(exampleScenario);
  useEffect(() => {
    if (example) void go("/workbench/new", { replace: true });
  }, [example]);
  const creating = id === "new" || !!example;
  const [choice, setChoice] = useState<{ taskId: string; scenario: string }>();
  const [draft, setDraft] = useState(defaultDraft);
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<Task[]>("/tasks"),
  });
  // An address for another browser's task must not silently show a different one.
  const task =
    id && !creating ? tasks.data?.find((t) => t.id === id) : tasks.data?.[0];
  const missing =
    id && !creating && tasks.isSuccess && !task
      ? Error("找不到这个任务。它可能已被清理，或属于另一个浏览器。")
      : undefined;
  // A choice belongs to one task, so navigation timing can never reset or leak it.
  const scenario =
    choice && choice.taskId === task?.id ? choice.scenario : "STANDARD";
  const graph = useQuery(graphQuery(task?.id));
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
        if (
          example &&
          draft.domain === defaultDraft.domain &&
          draft.mode === defaultDraft.mode &&
          draft.count === "三"
        )
          setChoice({ taskId: proposal.task.id, scenario: example });
        await go("/workbench/" + proposal.task.id);
        setExample(undefined);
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
      const target = action === "pay" ? payable(run!) : current?.id;
      const path =
        action === "execute" || action === "pay"
          ? "/events/" + target + "/execute"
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
          // A payment that already has a receipt returns no credential to submit.
          if (action !== "revoke" && !(action === "pay" && !result.mandate))
            await submitMandate(
              result,
              task.id,
              action === "confirm"
                ? graph.data!.proposal!.version
                : action === "approve"
                  ? approval!.confirmation.version
                  : run!.version,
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
    operation.error ?? tasks.error ?? missing ?? graph.error ?? candidate.error;
  const pending = !run && task?.status === "PENDING_CONFIRMATION";
  function clear() {
    reset();
    operation.reset();
  }
  // Back and forward change the address without calling navigate.
  useEffect(() => {
    if (!operation.isPending) clear();
  }, [id]);
  function navigate(next?: string) {
    setExample(undefined);
    clear();
    void go("/workbench/" + (next ?? "new"));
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
          outcome: outcome(graph.data),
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
          const known = outcome(client.getQueryData<Graph>(["graph", t.id]));
          return known ? { ...t, status: known.label, tone: known.tone } : t;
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
      setScenario: (scenario: string) =>
        task && setChoice({ taskId: task.id, scenario }),
      send,
    },
    loading: tasks.isPending || (pending && !creating && graph.isPending),
    error,
    refresh,
    selection,
    toolbar,
  };
}
