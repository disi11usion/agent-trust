import { Link } from "react-router";
import type { EventReport } from "../../../shared/src/model";
import {
  actionName,
  agentName,
  callState,
  verdictText,
  fieldName,
} from "../../../shared/src/words";
import { traceUrl } from "./ExecutionPoints";
import { fieldUrl } from "../../../shared/src/fieldGraph";
import { modes } from "../../../shared/src/drift";
export function DriftImpact({
  view: v,
  inspect,
}: {
  view: EventReport;
  inspect: (id: string) => void;
}) {
  const a = v.driftAnalysis;
  const nodes = new Map(v.fieldGraph.nodes.map((n) => [n.id, n]));
  const events = new Map(v.events.map((e) => [e.id, e]));
  const event = (id: string) => events.get(id)!;
  const affected = a.affectedExecutions.map(event);
  const jump = (id: string, label: string) => (
    <button className="jump" onClick={() => inspect(id)}>
      {label} #{event(id).eventNo}
    </button>
  );
  const valueCount = a.affectedFields.filter((x) => x.mode === "VALUE").length;
  return (
    <>
      {!!a.affectedFields.length && (
        <section>
          <b>关联字段 · {valueCount} 项明确值传递</b>
          <div className="button-row">
            {a.affectedFields.map((x) => {
              const n = nodes.get(x.nodeId)!;
              return (
                <Link
                  key={x.nodeId + x.mode}
                  to={fieldUrl(v, v.currentEventId, n.eventId, n.field)}
                >
                  #{event(n.eventId).eventNo} {fieldName(n.field)} ·{" "}
                  {modes[x.mode]}
                </Link>
              );
            })}
          </div>
        </section>
      )}
      {!!a.affectedCalls.length && (
        <details>
          <summary>相关登记（{a.affectedCalls.length}）</summary>
          {a.affectedCalls.map((id) => (
            <p key={id}>
              {jump(id, agentName(event(id).callee!))} ·{" "}
              {callState(event(id).state).label}
            </p>
          ))}
        </details>
      )}
      {affected.map((req) => {
        const app = req.application!;
        const receipt = app.receiptEventId && event(app.receiptEventId);
        const fields = a.affectedFields.filter(
          (x) => nodes.get(x.nodeId)?.eventId === req.id,
        );
        return (
          <article key={req.id}>
            <b>
              {actionName(req.action)} · 授权 v
              {req.effectiveAuthorizationVersion}
            </b>{" "}
            {jump(req.id, "查看申请")}
            <p>
              {fields
                .map(
                  (x) =>
                    fieldName(nodes.get(x.nodeId)!.field) +
                    " · " +
                    modes[x.mode],
                )
                .join("，") || "执行登记差异"}
            </p>
            <div className="button-row">
              {app.executionCallEventIds.map((id) => (
                <span key={id}>
                  {jump(id, "执行登记")} · {callState(event(id).state).label}
                </span>
              ))}
              {app.verdictEventIds.map((id) => (
                <span key={id}>
                  {jump(id, "查询 " + verdictText(event(id).output.value))}
                </span>
              ))}
              {!app.verdictEventIds.length && <span>未找到签名结论</span>}
              {receipt ? (
                <>
                  {jump(
                    receipt.executionBinding!.verdictEventId,
                    "回执引用的结论",
                  )}
                  {jump(receipt.id, "执行回执")}
                </>
              ) : (
                <span>未收到对应回执</span>
              )}
              {app.conflictEventIds.map((id) => (
                <span key={id}>{jump(id, "回执冲突")}</span>
              ))}
              {req.id !== v.currentEventId && (
                <Link to={traceUrl(v, req.id)}>切换到此申请追溯</Link>
              )}
            </div>
          </article>
        );
      })}
    </>
  );
}
