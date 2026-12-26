import { useState, useEffect } from "react";
import { api } from "./api";
import { useQuery } from "@tanstack/react-query";
import { type EventReport } from "../../../shared/src/model";

export async function fetchTrace(
  eventId: string,
  taskId?: string,
  fieldEvent?: string | null,
  field?: string | null,
) {
  if (!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(eventId))
    throw Error("事件编号格式无效，请输入完整 UUID。");
  const params =
    field != null || fieldEvent != null
      ? "?" +
        new URLSearchParams({
          fieldEvent: fieldEvent ?? eventId,
          field: field ?? "",
        })
      : "";
  const v = await api<EventReport>(
    "events/" + eventId + "/trace-report" + params,
  );
  if (taskId && taskId.toLowerCase() !== v.taskId)
    throw Error("事件与当前任务不匹配。");
  const focus = v.events.find((e) => e.id === eventId.toLowerCase());
  if (
    !v.integrity.trusted ||
    !focus ||
    v.currentEventId !== focus.id ||
    v.authorizationContext?.focusEventId !== focus.id ||
    v.driftAnalysis?.focusEventId !== focus.id ||
    (v.completeness && v.completeness.focusEventId !== focus.id) ||
    v.backwardTrace?.focusEventId !== focus.id ||
    v.backwardTrace.focusEventType !== focus.eventType
  )
    throw Error("无法核对追溯起点。");
  return v;
}

export function useTrace(
  eventId: string,
  taskId?: string,
  fieldEvent?: string | null,
  field?: string | null,
) {
  const query = useQuery({
    queryKey: ["trace", taskId, eventId, fieldEvent, field],
    queryFn: () => fetchTrace(eventId, taskId, fieldEvent, field),
    refetchOnMount: "always",
    refetchOnWindowFocus: true,
    refetchInterval: ({ state }) =>
      state.data?.state === "RUNNING" && !state.error ? 1500 : 10000,
  });
  // Do not render an earlier owner's snapshot while rechecking a deep link.
  const verified =
    query.isFetchedAfterMount && !query.isError ? query.data : undefined;
  const fieldView = field != null || fieldEvent != null;
  const [previous, remember] = useState<EventReport>();
  // Only keep a verified view from this mounted task while another known event loads.
  const switching =
    !verified &&
    !fieldView &&
    query.isFetching &&
    !query.isError &&
    previous?.events.some((e) => e.id === eventId);
  const view = switching ? previous : verified;
  useEffect(() => {
    if (!switching) remember(fieldView ? undefined : verified);
  }, [fieldView, verified, switching]);
  return {
    view,
    switching,
    fieldView,
    error: query.error,
    reload: () => void query.refetch(),
  };
}
