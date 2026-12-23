import { useState, useRef, useLayoutEffect } from "react";
import { views, project } from "../lib/graph";
import {
  isTraceTarget,
  matchesReview,
  type Task,
  type Graph,
  type Review,
} from "../lib/model";
import { api } from "../lib/api";

export function useTraceSelection(
  task: Task | undefined,
  graph: Graph | undefined,
) {
  const [target, setTarget] = useState<string>();
  const [selected, select] = useState<string>();
  const [view, setView] = useState(views[0]);
  const [expanded, expand] = useState(false);
  const [snapshot, setSnapshot] = useState<Review>();
  const [field, setField] = useState<string>();
  const requests = graph?.events.filter(isTraceTarget) ?? [];
  const current = requests.find((e) => e.id === target) ?? requests.at(-1);
  // Only the selected task and event may supply the visible report.
  const review =
    snapshot && task && current && matchesReview(snapshot, task.id, current.id)
      ? snapshot
      : undefined;
  const [risk, setRisk] = useState<string[]>();
  const path =
    risk && review
      ? risk
      : field
        ? review?.report.parameterPaths[field]
        : undefined;
  const visible = graph && project(graph, review, views[0]);
  const focus =
    visible?.events.find((e) => e.id === selected) ??
    review?.report.current ??
    current ??
    visible?.events.at(-1);
  function reset(id?: string) {
    setSnapshot(undefined);
    expand(false);
    setTarget(id);
    select(id);
    showView(views[0]);
  }

  const jumpTarget = useRef<string | undefined>(undefined);
  useLayoutEffect(() => {
    if (!review || jumpTarget.current !== review.report.currentEventId) return;
    jumpTarget.current = undefined;
    document.getElementById("evidence")?.focus({ preventScroll: true });
    document.getElementById("verdict")?.scrollIntoView({ block: "start" });
  }, [review]);

  async function reconstruct(taskId: string, eventId: string, source?: string) {
    // Discard the old report before waiting for an independent reconstruction.
    setSnapshot(undefined);
    showView(views[0]);
    const result = graph?.run
      ? await api<Review>("/events/" + eventId + "/trace-report")
      : await api<Review>("/events/" + eventId + "/reconstruct", {});
    if (!matchesReview(result, taskId, eventId)) {
      throw Error("重建报告与当前任务或事件不匹配，请刷新数据。");
    }
    showView(views[0]);
    // Highlight only the path returned again by the new target's own report.
    if (source) {
      const signal = result.report.riskSignals.find(
        (s) => s.sourceEventId === source && s.affectedRequestId === eventId,
      );
      if (!signal || !result.execution.fullHistoryVerified)
        throw Error("关联申请未通过复验，请刷新数据。");
      setRisk(signal.propagationPath);
      expand(true);
      jumpTarget.current = eventId;
    }
    setSnapshot(result);
    select(
      source
        ? eventId
        : (result.historicalAssessment?.firstDeviation ?? eventId),
    );
  }
  // Historical ALLOW alone cannot confirm a side effect.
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
      graph &&
      !project(graph, review, view).events.some((e) => e.id === id)
    ) {
      showView(views[0]);
    }
    requestAnimationFrame(() =>
      document
        .getElementById("event-detail")
        ?.scrollIntoView({ block: "start" }),
    );
  }

  function showView(name: string) {
    setRisk(undefined);
    setField(undefined);
    setView(name);
  }

  function traceField(name: string) {
    setRisk(undefined);
    setField(name);
    setView(name === "maximumBudget" ? views[0] : "参数血缘");
    expand(true);
    select(current?.id);
    requestAnimationFrame(() =>
      document
        .getElementById("parameter-paths")
        ?.scrollIntoView({ block: "start" }),
    );
  }

  function selectEvidence(id: string) {
    if (!path?.includes(id)) {
      showView(views[0]);
    }
    expand(true);
    inspect(id);
  }

  return {
    target,
    requests,
    current,
    review,
    committed,
    reset,
    reconstruct,
    visible,
    focus,
    path,
    view,
    expanded,
    expand,
    field,
    inspect,
    showView,
    traceRisk(ids: string[], id: string) {
      showView(views[0]);
      setRisk(ids);
      expand(true);
      select(id);
      requestAnimationFrame(() =>
        document
          .getElementById("event-detail")
          ?.scrollIntoView({ block: "start" }),
      );
    },
    traceField,
    selectEvidence,
  };
}
