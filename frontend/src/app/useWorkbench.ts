import { useEffect, useState } from "react";
import type { Jump } from "../features/trace/ForwardSources";
import { useTraceSelection } from "./useTraceSelection";
import type { TraceAction } from "../features/trace/TraceToolbar";
import { useMutation, useQuery } from "@tanstack/react-query";
import {
  approvalCandidate,
  isTraceTarget,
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
  });

  const selection = useTraceSelection(task, graph.data);
  const { target, current, review, requests, committed, reset, reconstruct } =
    selection;
  const approval =
    task?.status === "WAITING_APPROVAL" ? approvalCandidate(review) : undefined;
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
      await api(
        path,
        action === "confirm"
          ? { version: graph.data!.proposal!.version, inputs: scenario }
          : action === "approve"
            ? approval!.confirmation
            : action === "revoke"
              ? { version: current!.authorizationVersion }
              : {},
      );
      reset();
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
  const error = operation.error ?? tasks.error ?? graph.error;
  const pending = task?.status === "PENDING_CONFIRMATION";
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
      tasks: tasks.data ?? [],
      current: creating ? undefined : task?.id,
      busy,
      navigate,
      verifiedAction: committed?.action,
    },
    setup: {
      task: !creating && pending ? task : undefined,
      proposal: !creating ? graph.data?.proposal : null,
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
