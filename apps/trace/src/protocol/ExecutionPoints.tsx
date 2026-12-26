import { Button } from "@heroui/react";
import { useState } from "react";
import { Link } from "react-router";
import { typeText } from "./Evidence";
import type { Evidence, View } from "../../../shared/src/model";
import {
  actionName,
  agentName,
  conclusion,
  headline,
  reasons,
} from "../../../shared/src/words";

export const traceUrl = (view: View, id: string) =>
  "/" + view.taskId + "?event=" + id;
export const points = (v: View) =>
  v.events.filter((e) =>
    ["EXEC_REQ", "EXEC_RESULT", "VERDICT"].includes(e.eventType),
  );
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
      (reasons[e.output.reasonCode] ?? e.output.value) +
      (v.events.some((r) => r.executionBinding?.verdictEventId === e.id)
        ? " · 回执已引用"
        : " · 未见回执引用")
    );
  const proposal = v.proposals.find((p) => p.id === e.id);
  const status = proposal
    ? conclusion(proposal).label +
      " · " +
      (proposal.executed ? "有回执" : "未收到回执")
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
      {copied || "复制追溯链接"}
    </Button>
  );
}
