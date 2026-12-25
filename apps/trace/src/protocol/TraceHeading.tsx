import { Button } from "@heroui/react";
import { Link, useNavigate } from "react-router";
import { actionName, agentName, valueText } from "../../../shared/src/words";
import type { Evidence, EventReport } from "../../../shared/src/model";
import {
  points,
  caption,
  summary,
  traceUrl,
  CopyTraceLink,
} from "./ExecutionPoints";
export function TraceHeading({
  v,
  focus,
  reload,
}: {
  v: EventReport;
  focus: Evidence;
  reload: () => void;
}) {
  const navigate = useNavigate();
  const amount = focus.lineage?.find(
    (l) => l.field === "amountMinor" && !l.sensitive,
  )?.actual;
  const title =
    focus.eventType === "EXEC_RESULT"
      ? agentName(focus.agentId) + actionName(focus.action)
      : focus.eventType === "EXEC_REQ"
        ? agentName(focus.agentId)
        : caption(focus);
  const choices = points(v);
  if (!choices.includes(focus)) choices.unshift(focus);
  return (
    <>
      <div className="head60">
        <h1 tabIndex={-1}>
          {title}
          {amount ? " " + valueText("amountMinor", amount) : ""}是怎么来的
        </h1>
        <div className="button-row">
          <Link to={"/" + v.taskId}>返回完整任务</Link>
          <CopyTraceLink />
          <Button variant="outline" onPress={reload}>
            重新核验
          </Button>
        </div>
      </div>
      <div className="trace-header">
        <label>
          追溯起点
          <select
            value={focus.id}
            onChange={(e) => navigate(traceUrl(v, e.target.value))}
          >
            {choices.map((e) => (
              <option key={e.id} value={e.id}>
                {caption(e)}
              </option>
            ))}
          </select>
        </label>
        <div>
          <strong>{summary(v, focus)}</strong>

          <small>
            任务 #{v.taskId.slice(0, 8)} · 已复验 {v.events.length} 条证据
          </small>
        </div>
      </div>
      <p>
        {agentName(focus.agentId)} · {caption(focus)}。
        {v.authorizationContext.authorizationVersion && (
          <>依据授权第 {v.authorizationContext.authorizationVersion} 版。</>
        )}
      </p>
    </>
  );
}
