import { Link2 } from "lucide-react";
import { Button } from "@heroui/react";
import { useState } from "react";
import { Link } from "react-router";
import { typeText } from "./Evidence";
import type { Evidence, View, EventReport } from "../../../shared/src/model";
import {
  actionName,
  agentName,
  conclusion,
  headline,
  reasonText,
} from "../../../shared/src/words";

export const traceUrl = (view: View, id: string) =>
  "/" + view.taskId + "?event=" + id;
export const points = (v: View) =>
  v.events.filter((e) =>
    ["EXEC_REQ", "EXEC_RESULT", "VERDICT"].includes(e.eventType),
  );
// Keep the initial execution point as a way back through multiple upstream hops.
export function focusParams(
  v: EventReport,
  params: URLSearchParams,
  id: string,
  side: boolean,
) {
  const field = params.get("path");
  const anchors = points(v);
  const from =
    anchors.find((e) => e.id === params.get("from")) ??
    anchors.find((e) => e.id === v.currentEventId);
  const next = new URLSearchParams(params);
  next.set("event", id);
  next.delete("inspect");

  if (from && from.id !== id) next.set("from", from.id);
  else next.delete("from");
  if (side) next.set("side", "1");
  else next.delete("side");
  if (
    field &&
    !v.events.find((e) => e.id === id)?.lineage?.some((l) => l.field === field)
  )
    next.delete("path");
  return next;
}
export function eventTitle(e: Evidence) {
  if (e.eventType === "EXEC_RESULT")
    return agentName(e.agentId) + actionName(e.action);
  if (e.eventType === "EXEC_REQ" || e.eventType === "RETURN")
    return agentName(e.agentId);
  if (e.eventType === "VERDICT") return actionName(e.action) + "结论";
  return typeText(e.eventType);
}

export const shortCaption = (e: Evidence) => `#${e.eventNo} ${eventTitle(e)}`;

export const caption = (e: Evidence) =>
  "#" +
  e.eventNo +
  " " +
  typeText(e.eventType) +
  " · " +
  agentName(e.agentId) +
  (e.eventType === e.action ? "" : " · " + actionName(e.action));

export function summary(v: View, e: Evidence) {
  if (e.eventType === "VERDICT")
    return (
      reasonText(e.output.reasonCode) +
      (v.events.some((r) => r.executionBinding?.verdictEventId === e.id)
        ? " · 回执已引用"
        : " · 未见回执引用")
    );
  const proposal = v.proposals.find((p) => p.id === e.id);
  const status = proposal
    ? "当前评估 · " +
      conclusion(proposal).label +
      " · " +
      (proposal.executionStatus === "CONFLICT"
        ? "回执冲突"
        : proposal.executed
          ? "有回执"
          : "未收到回执")
    : e.eventType === "EXEC_RESULT"
      ? "已收到签名回执"
      : e.application
        ? (e.application.receiptEventId ? "已有执行回执" : "未收到回执") +
          (e.latestVerdictEventId ? "" : " · 未找到已签发的执行结论")
        : "";
  return [headline(e), status].filter(Boolean).join(" · ");
}

export function TraceLink({
  view,
  event,
  from,
}: {
  view: View;
  event: Evidence;
  from?: string;
}) {
  return (
    <Link
      className="trace-link"
      to={traceUrl(view, event.id) + (from ? "&from=" + from : "")}
    >
      反向追溯 #{event.eventNo}
    </Link>
  );
}

export function ExecutionPoints({ view }: { view: View }) {
  const list = points(view);
  if (!list.length) return null;
  return (
    <section className="panel">
      <h2>关键执行点</h2>
      {list.map((e) => (
        <div key={e.id} className="execution-point" data-kind={e.eventType}>
          <div>
            <b>{caption(e)}</b>
            <small>{summary(view, e)}</small>
          </div>
          <TraceLink view={view} event={e} />
        </div>
      ))}
    </section>
  );
}

export function CopyTraceLink() {
  const [copied, copy] = useState("");
  return (
    <Button
      className="copy-link"
      aria-label={copied || "复制追溯链接"}
      variant="outline"
      onPress={async () => {
        try {
          await navigator.clipboard.writeText(location.href);
          copy("已复制");
        } catch {
          copy("请复制地址栏链接");
        }
      }}
    >
      <Link2 />
      <span>{copied || "复制追溯链接"}</span>
    </Button>
  );
}
