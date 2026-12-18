import { lazy, Suspense, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Button, Spinner } from "@heroui/react";
import { Maximize2, Minimize2 } from "lucide-react";
import {
  approvalCandidate,
  project,
  isTraceTarget,
  matchesReview,
  views,
  type Task,
  type Graph,
  type Review,
} from "../lib/model";
import { api } from "../lib/api";
import { Shell } from "./Shell";
import { Setup } from "../features/setup/Setup";
import { defaultDraft, requestText } from "../features/setup/draft";
import { TraceToolbar, type TraceAction } from "../features/trace/TraceToolbar";
import { Inspector } from "../features/trace/Inspector";
import { Timeline } from "../features/trace/Timeline";

const Canvas = lazy(() => import("../features/trace/Canvas"));

export function Workbench() {
  const [active, setActive] = useState<string>();
  const [target, setTarget] = useState<string>();
  const [selected, select] = useState<string>();
  const [view, setView] = useState(views[0]);
  const [expanded, expand] = useState(false);
  const [snapshot, setSnapshot] = useState<Review>();
  const [creating, create] = useState(false);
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
  const [field, setField] = useState<string>();
  const requests = graph.data?.events.filter(isTraceTarget) ?? [];
  const current = requests.find((e) => e.id === target) ?? requests.at(-1);
  const review =
    snapshot && task && current && matchesReview(snapshot, task.id, current.id)
      ? snapshot
      : undefined;
  const path = field ? review?.report.parameterPaths[field] : undefined;
  const visible = graph.data && project(graph.data, review, views[0]);
  const focus =
    visible?.events.find((e) => e.id === selected) ??
    review?.report.current ??
    current ??
    visible?.events.at(-1);
  const approval =
    task?.status === "WAITING_APPROVAL" ? approvalCandidate(review) : undefined;
  function reset(id?: string) {
    setSnapshot(undefined);
    setField(undefined);
    expand(false);
    setTarget(id);
    select(id);
    setView(views[0]);
  }

  async function reconstruct(taskId: string, eventId: string) {
    const result = await api<Review>("/events/" + eventId + "/reconstruct", {});
    if (!matchesReview(result, taskId, eventId)) {
      throw Error("重建报告与当前任务或事件不匹配，请刷新数据。");
    }
    setView(views[0]);
    setField(undefined);
    setSnapshot(result);
    select(result.historicalAssessment?.firstDeviation ?? eventId);
  }
  const operation = useMutation({
    mutationFn: async (action: "new" | "confirm" | TraceAction) => {
      if (action === "new") {
        const proposal = await api<{ task: Task }>("/tasks", {
          originalRequest: requestText(draft),
          domain: draft.domain,
        });
        await tasks.refetch({ throwOnError: true });
        setActive(proposal.task.id);
        setScenario("STANDARD");
        create(false);
        reset();
        return;
      }
      if (!task) throw Error("当前任务不存在，请刷新数据。");
      if (action === "rebuild") {
        setSnapshot(undefined);
        setField(undefined);
        setView(views[0]);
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
  const setup = creating || !task || pending;
  const committed =
    review?.execution.status === "COMMITTED" &&
    review.execution.fullHistoryVerified &&
    review.execution.resource &&
    review.recordedDecisionStatus === "VERIFIED"
      ? review.report.current
      : undefined;
  function inspect(id: string) {
    select(id);
    if (
      review &&
      graph.data &&
      !project(graph.data, review, view).events.some((e) => e.id === id)
    ) {
      setView(views[0]);
      setField(undefined);
    }
    requestAnimationFrame(() =>
      document
        .getElementById("event-detail")
        ?.scrollIntoView({ block: "start" }),
    );
  }
  function navigate(id?: string) {
    if (id) setActive(id);
    setScenario("STANDARD");
    create(!id);
    reset();
    operation.reset();
  }
  return (
    <Shell
      tasks={tasks.data ?? []}
      current={creating ? undefined : task?.id}
      busy={busy}
      navigate={navigate}
      verifiedAction={committed?.action}
    >
      {error && (
        <div className="error" role="alert">
          {error.message}
          <Button
            size="sm"
            variant="ghost"
            onPress={() => {
              reset(target);
              operation.reset();
              void tasks.refetch();
              if (task) void graph.refetch();
            }}
          >
            刷新数据
          </Button>
        </div>
      )}
      {tasks.isPending || (pending && !creating && graph.isPending) ? (
        <div className="loading">
          <Spinner aria-label="加载任务" />
        </div>
      ) : setup ? (
        <Setup
          task={!creating && pending ? task : undefined}
          proposal={!creating ? graph.data?.proposal : null}
          busy={busy || (!!pending && !creating && !graph.data?.proposal)}
          send={operation.mutate}
          draft={draft}
          setDraft={setDraft}
          scenario={scenario}
          setScenario={setScenario}
        />
      ) : (
        <>
          <article className="workspace">
            <TraceToolbar
              task={task}
              graph={graph.data}
              requests={requests}
              current={current}
              review={review}
              committed={committed}
              approval={approval}
              busy={busy}
              rebuilding={busy && operation.variables === "rebuild"}
              send={operation.mutate}
              reset={reset}
            />
            <nav className="views" aria-label="图形视图">
              {views.map((v) => (
                <button
                  key={v}
                  aria-pressed={view === v}
                  disabled={
                    (!review ||
                      review.report.reconstructionStatus === "INVALID") &&
                    v !== views[0]
                  }
                  onClick={() => {
                    setField(undefined);
                    setView(v);
                  }}
                >
                  {v}
                </button>
              ))}
            </nav>
            <div className="plot">
              {graph.data && (
                <Suspense fallback={<Spinner aria-label="加载画布" />}>
                  <Canvas
                    key={task.id}
                    graph={graph.data}
                    path={path}
                    review={review}
                    view={view}
                    select={inspect}
                    selected={focus?.id}
                    expanded={expanded}
                  />
                </Suspense>
              )}
              <Button
                size="sm"
                className="expand"
                variant="outline"
                onPress={() => expand(!expanded)}
              >
                {expanded ? <Minimize2 size={15} /> : <Maximize2 size={15} />}
                {expanded ? "按委托折叠" : "展开全部事件"}
              </Button>
              <a className="jump" href="#evidence">
                查看证据 ↓
              </a>
            </div>
            <Timeline
              events={visible?.events ?? []}
              selected={focus?.id}
              select={inspect}
            />
          </article>
          {visible && (
            <Inspector
              key={review?.report.currentEventId ?? task.id}
              graph={visible}
              review={review}
              event={focus}
              field={field}
              trace={(name) => {
                setField(name);
                setView(name === "maximumBudget" ? views[0] : "参数血缘");
                expand(true);
                select(current?.id);
                requestAnimationFrame(() =>
                  document
                    .getElementById("parameter-paths")
                    ?.scrollIntoView({ block: "start" }),
                );
              }}
              select={(id) => {
                if (!path?.includes(id)) {
                  setField(undefined);
                  setView(views[0]);
                }
                expand(true);
                inspect(id);
              }}
            />
          )}
        </>
      )}
    </Shell>
  );
}
