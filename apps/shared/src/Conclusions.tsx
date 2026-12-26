import { useContext } from "react";
import type { Proposal, View } from "./model";
import type { ReactNode } from "react";
import { Raw, Tag, Term } from "./Raw";
import {
  actionName,
  conclusion,
  fieldName,
  reasonText,
  verdictText,
  valueText,
} from "./words";

/** Say which value changed where, instead of only naming the rule. */
function detail(
  view: View,
  { id, action, currentAssessment: assessment }: Proposal,
) {
  const drift = view.events
    .find((e) => e.id === id)
    ?.lineage?.find((l) => l.state === "PARAMETER_DRIFT");
  if (assessment.reasonCode !== "PARAMETER_DRIFT" || !drift)
    return reasonText(assessment.reasonCode);
  const [before] = Object.values(drift.sources);
  return `发生偏移 · ${fieldName(drift.field)}在${actionName(action)}这一步从 ${valueText(drift.field, before)} 变成了 ${valueText(drift.field, drift.actual)}`;
}

/** The trace conclusion and the demo opinion side by side. They never feed each other. */
export function Conclusions({ view, note }: { view: View; note?: ReactNode }) {
  const raw = useContext(Raw);

  const tones = view.proposals.map((p) => conclusion(p).tone);
  const tone =
    view.revoked || view.expired || tones.includes("bad")
      ? "bad"
      : tones.includes("good")
        ? "good"
        : undefined;
  return (
    <div className="halves even">
      <section className="notice verdict" data-tone={tone} aria-live="polite">
        <h2>调用链追溯结论</h2>
        <p className="muted">只说明调用链是否完整、可查、未越权，不评价业务</p>
        {view.revoked && <p>授权已撤销</p>}
        {view.expired && <p>授权已过期</p>}
        {view.state === "RUNNING" && (
          <p>
            {["AUTHORIZE", "RECONFIRM"].includes(
              view.events.at(-1)?.eventType ?? "",
            )
              ? "凭证已签发，尚未收到本轮编排上报。"
              : "正在接收上报…"}
          </p>
        )}
        {view.state === "INTERRUPTED" && <p>运行中断，执行状态需核对回执。</p>}
        {!view.proposals.length && view.state === "ENDED" && (
          <p>没有执行申请</p>
        )}
        {view.proposals.map((p) => {
          const { tone, label } = conclusion(p);
          return (
            <article key={p.id} className="proposal60">
              <b>
                <Term text={actionName(p.action)} raw={p.action} />
              </b>
              <p>
                当前申请评估（只读推导）{" "}
                <Tag tone={tone + " solid"} label={label} />
              </p>
              <p>{detail(view, p)}</p>
              {p.latestSignedAssessment && (
                <p>
                  最近签名查询 · {verdictText(p.latestSignedAssessment.value)} ·{" "}
                  {reasonText(p.latestSignedAssessment.reasonCode)}
                </p>
              )}
              <p className="muted">
                {p.executionStatus === "CONFLICT"
                  ? "回执冲突，执行结果未知"
                  : p.executed
                    ? "执行方已签名报告执行"
                    : "未收到执行回执，执行结果未知"}
              </p>
              {raw && <code>{p.currentAssessment.reasonCode}</code>}
            </article>
          );
        })}
      </section>
      {note}
    </div>
  );
}
