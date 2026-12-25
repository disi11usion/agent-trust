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
  return useQuery({
    queryKey: ["trace", taskId, eventId, fieldEvent, field],
    queryFn: () => fetchTrace(eventId, taskId, fieldEvent, field),
    refetchOnMount: "always",
    refetchOnWindowFocus: true,
    refetchInterval: ({ state }) =>
      state.data?.state === "RUNNING" && !state.error ? 1500 : 10000,
  });
}
