import type { Lineage, Provenance, View } from "../../../shared/src/model";
import { Term } from "../../../shared/src/Raw";
import { agentName, fieldName } from "../../../shared/src/words";

export const sourceText: Record<Provenance["kind"], [string, string]> = {
  CALLER_SUPPLIED: [
    "调用方提供",
    "来自调用方签名的参数。签名能确认谁提供了值，不能证明业务事实正确。",
  ],
  SIGNED_FAILURE: ["签名失败结果", "错误码由失败结果的报告方签名上报。"],
  SIGNED_WITNESS: [
    "签名回执见证",
    "工具签名回执已核对，保存在来源事件的签名结果中。见证只覆盖回执所报的字段。",
  ],
  AGENT_COMPUTED: [
    "智能体计算声明",
    "平台保留声明的计算输入，未核验业务公式。",
  ],
  AGENT_GENERATED: ["自行生成", "由该主体在签名结果中自行报告。"],
  EXTERNAL_UNTRUSTED: [
    "外部不可信信息",
    "原样转交或再次签名不会改变外部信息的来源性质。",
  ],
  UNRESOLVED: [
    "来源无法确定",
    "当前证据无法为实际值建立连续且唯一的来源。预期值的证明不适用于改变后的值。",
  ],
};

export function FieldOrigin({
  view,
  lineage: l,
  pick,
}: {
  view: View;
  lineage: Lineage;
  pick?: (id: string) => void;
}) {
  function location(p: Provenance) {
    const kind = <Term text={sourceText[p.kind][0]} raw={p.kind} />;
    if (p.kind === "UNRESOLVED") return kind;
    const e = view.events.find((x) => x.id === p.eventId);
    const title =
      p.kind === "CALLER_SUPPLIED"
        ? "签名调用"
        : p.kind === "SIGNED_WITNESS"
          ? "含工具回执的结果"
          : "来源事件";
    const label = e ? title + " #" + e.eventNo : "";
    return (
      <>
        {kind} · <Term text={agentName(p.agentId)} raw={p.agentId} /> ·{" "}
        <Term text={fieldName(p.field)} raw={p.field} />
        {e && (
          <div>
            {pick ? (
              <button className="jump" onClick={() => pick(e.id)}>
                {label}
              </button>
            ) : (
              label
            )}
          </div>
        )}
      </>
    );
  }
  return (
    <div className="field-origin">
      {l.transfer === "DRIFT" && <b className="bad">转交偏移</b>}
      {l.transfer === "MISSING" && (
        <b className="bad">
          {l.state === "VERIFIED"
            ? "字段值与上游一致，但本次调用未记录该字段的转交过程。"
            : "未见字段转交记录"}
        </b>
      )}
      <div>{location(l.provenance)}</div>
      {l.expectedProvenance && (
        <div className="muted">
          预期值来源 · {location(l.expectedProvenance)}
        </div>
      )}
    </div>
  );
}
