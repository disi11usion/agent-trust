import { Link } from "react-router";
import { agentName, fieldName, valueText } from "../../../shared/src/words";
import { DriftImpact } from "./DriftImpact";
import type { EventReport } from "../../../shared/src/model";
import { fieldUrl, issueText } from "../../../shared/src/fieldGraph";
import {
  explanations,
  firstChanges,
  type Observation,
} from "../../../shared/src/drift";

type Inspect = (id: string) => void;
const stage = (o: Observation) =>
  o.stage === "TRANSFER" ? "转交偏移" : "结果偏移";

export function Comparison({ o }: { o: Observation }) {
  const values = [
    ["原始依据", o.original],
    ["转交值", o.forwarded],
    ["结果值", o.actual],
  ];
  return (
    <dl className="drift-values">
      {values.map(([label, value], i) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>
            {o.sensitive
              ? "已隐藏"
              : value == null
                ? "无对应记录"
                : valueText(
                    i === 2 ? (o.resultField ?? o.sourceField) : o.sourceField,
                    value,
                  )}
          </dd>
        </div>
      ))}
    </dl>
  );
}

export function DriftPanel({
  view: v,
  inspect,
  choose,
}: {
  view: EventReport;
  inspect: Inspect;
  choose?: Inspect;
}) {
  const a = v.driftAnalysis;
  const first = firstChanges(a);
  const events = new Map(v.events.map((e) => [e.id, e]));
  const nodes = new Map(v.fieldGraph.nodes.map((n) => [n.id, n]));
  const event = (id: string) => events.get(id)!;
  const jump = (id: string, label: string) => (
    <button className="jump" onClick={() => inspect(id)}>
      {label} #{event(id).eventNo}
    </button>
  );
  const affected = a.affectedExecutions.map(event);
  const gaps = a.boundaries.filter(
    (b) => !["RESULT_DRIFT", "TRANSFER_DRIFT"].includes(b.reason),
  );
  if (
    !a.roots.length &&
    !a.observations.length &&
    !a.callDifferences.length &&
    !a.unlocalizedVerdict
  )
    return null;
  const head = first[0];
  const title = head
    ? "首次可观察偏移 " + a.firstDrifts.length + " 处"
    : a.unlocalizedVerdict
      ? "结论报告参数偏移，未定位到可比较字段"
      : gaps.length
        ? "有证据缺口，未定位到字段偏移"
        : "未观察到字段偏移";
  const any = !!(
    a.observations.length ||
    gaps.length ||
    a.callDifferences.length ||
    a.unlocalizedVerdict
  );
  if (!any)
    return (
      <p className="muted drift-clean">{title} · 仅核对已声明且可比较的依据</p>
    );
  return (
    <details className="drift-panel">
      <summary>
        <strong>{title}</strong>
        {head && (
          <>
            {" "}
            · #{event(head.eventId).eventNo} {stage(head)} ·{" "}
            {fieldName(head.sourceField)}
          </>
        )}
        {affected.length > 0 && (
          <>
            {" "}
            · 关联 {affected.length} 份申请
            {affected.every((e) => !e.application?.receiptEventId)
              ? "，未收到对应回执"
              : ""}
          </>
        )}
        {!!a.callDifferences.length && (
          <> · 另有 {a.callDifferences.length} 处登记差异</>
        )}
      </summary>
      <p className="muted">
        沿当前字段依赖查找最早能观察到的差异。仅说明签名证据，无法证明未记录的过程。
      </p>
      {a.observations.map((o, i) => {
        const earliest = a.firstDrifts.includes(o.id);
        return (
          <article key={o.id + i}>
            <b>
              {earliest ? "首次 · " : "后续 · "}
              {stage(o)} · #{event(o.eventId).eventNo} {agentName(o.signer)}签名
            </b>
            <p>
              {o.sourceField === o.resultField
                ? o.sourceField
                : o.sourceField + " → " + (o.resultField ?? "执行登记")}{" "}
              · {agentName(o.caller)} 登记调用 {agentName(o.callee)}
              {o.reporter && " · " + agentName(o.reporter) + " 上报结果"}
            </p>
            <Comparison o={o} />
            <p>{explanations[o.outcome]}</p>
            <div className="button-row">
              {jump(o.eventId, earliest ? "定位首次偏移" : "查看偏移")}
              {jump(o.sourceEventId, "原始依据")}
              {jump(o.callEventId, "调用登记")}
              {o.resultEventId && o.resultField && (
                <Link
                  to={fieldUrl(
                    v,
                    v.currentEventId,
                    o.resultEventId,
                    o.resultField,
                  )}
                >
                  查看字段依赖
                </Link>
              )}
              {choose && o.targetNodeId && (
                <button
                  className="jump"
                  onClick={() => choose(o.targetNodeId!)}
                >
                  选中图中字段
                </button>
              )}
            </div>
            <small>尝试 {o.attemptId}</small>
          </article>
        );
      })}
      {!choose && !!gaps.length && (
        <section>
          <b>判断边界</b>
          {gaps.map((b, i) => (
            <p key={i}>
              {jump(nodes.get(b.target)!.eventId, b.reference)} ·{" "}
              {issueText[b.reason]}
            </p>
          ))}
        </section>
      )}
      {!!a.callDifferences.length && (
        <section>
          <b>仅见登记差异，未认定结果受影响</b>
          {a.callDifferences.map((d) => (
            <p key={d.callEventId + d.sourceEventId + d.field}>
              {jump(d.callEventId, "登记")} · {d.field} ·{" "}
              {jump(d.sourceEventId, "来源")}
            </p>
          ))}
        </section>
      )}
      <DriftImpact view={v} inspect={inspect} />
      {jump(v.currentEventId, "返回原执行点")}
    </details>
  );
}
