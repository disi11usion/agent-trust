import { Button } from "@heroui/react";
import { useContext } from "react";
import type { Proposal, View } from "./model";
import type { Judgement } from "./plugin";
import { Raw, Tag, Term } from "./Raw";
import {
  actionName,
  byImportance,
  conclusion,
  fieldName,
  reasons,
  valueText,
} from "./words";

/** Say which value changed where, instead of only naming the rule. */
function detail(view: View, { id, action, assessment }: Proposal) {
  const drift = view.events
    .find((e) => e.id === id)
    ?.lineage?.find((l) => l.state === "PARAMETER_DRIFT");
  if (assessment.reasonCode !== "PARAMETER_DRIFT" || !drift)
    return reasons[assessment.reasonCode] ?? assessment.reasonCode;
  const [before] = Object.values(drift.sources);
  return `发生偏移 · ${fieldName(drift.field)}在${actionName(action)}这一步从 ${valueText(drift.field, before)} 变成了 ${valueText(drift.field, drift.actual)}`;
}

/** The trace conclusion and the demo opinion side by side. They never feed each other. */
export function Conclusions({ view, note }: { view: View; note?: Judgement }) {
  const raw = useContext(Raw);

  const tones = view.proposals.map((p) => conclusion(p).tone);
  const tone =
    view.revoked || tones.includes("bad")
      ? "bad"
      : tones.includes("good")
        ? "good"
        : undefined;
  return (
    <div className="halves even">
      <section className="notice verdict" data-tone={tone} aria-live="polite">
        <h2>调用链追溯结论</h2>
        <p className="muted">只说明调用链是否完整、可查、未越权，不评价业务</p>
        {view.revoked && (
          <p>
            {view.authorizationHistory.find(
              (g) => g.authorizationVersion === view.version,
            )?.revocationEventId
              ? "授权已撤销"
              : "授权已过期"}
          </p>
        )}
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
              <Tag tone={tone + " solid"} label={label} />
              <p>{detail(view, p)}</p>
              <small>
                {p.assessmentSource === "SIGNED_QUERY"
                  ? "最近签名查询"
                  : "当前申请评估（只读推导）"}
              </small>
              <p className="muted">
                {p.executed ? "已执行，有签名回执" : "没有收到执行回执"}
              </p>
              {raw && <code>{p.assessment.reasonCode}</code>}
            </article>
          );
        })}
      </section>
      {note && (
        <aside className="notice demo-note">
          <h2>演示判断</h2>
          <p className="muted">由演示页面按业务规则算出，证据链平台不参与</p>
          <strong>{note.title}</strong>
          <p>{note.detail}</p>
        </aside>
      )}
    </div>
  );
}

/** Requests the owner reserved for a second look. */
export function Pending({
  view,
  busy,
  again,
}: {
  view: View;
  busy: boolean;
  again: (p: Proposal) => void;
}) {
  if (view.revoked) return null;
  return view.proposals
    .filter((p) => p.canConfirm)
    .map((p) => (
      <div key={p.id} className="callout pending">
        <div>
          <b>现在需要你：确认{actionName(p.action)}</b>
          <p>
            {byImportance(Object.entries(p.content), ([k]) => k)
              .slice(0, 5)
              .map(([k, x]) => `${fieldName(k)} ${valueText(k, x)}`)
              .join("，")}
          </p>
          <p className="muted">内容有任何变化，这次确认就作废。</p>
        </div>
        <Button isDisabled={busy} onPress={() => again(p)}>
          确认{actionName(p.action)}
        </Button>
      </div>
    ));
}
