import { useContext, useState } from "react";
import { fieldUrl } from "../../../shared/src/fieldGraph";
import { FieldOrigin, sourceText } from "./FieldOrigin";
import type { Evidence, View } from "../../../shared/src/model";
import { Raw, State, Term } from "../../../shared/src/Raw";
import { trace, type Hop } from "./trace";
import {
  actionName,
  agentName,
  byImportance,
  fieldName,
  fieldState,
  origins,
  valueText,
} from "../../../shared/src/words";

const places: Record<string, string> = {
  input: "调用参数里的",
  self: "同一份结果里的",
};
/** Name one source reference without assuming what kind of agent it came from. */
function source(view: View, id: string) {
  const event = view.events.find((e) => e.id === id);
  return event
    ? `#${event.eventNo} ${agentName(event.agentId)}的`
    : (places[id] ?? `${agentName(id)}签名回执里的`);
}

/** The origin of the current value is independent of its immediate comparison. */
export function FieldTable({
  view,
  event,
  pick,
  focus,
}: {
  view: View;
  event: Evidence;
  pick?: (id: string) => void;
  focus?: string;
}) {
  const raw = useContext(Raw);
  if (!event.lineage?.length) return <p>这一步没有可核对的字段。</p>;
  return (
    <table className="fields">
      <thead>
        <tr>
          <th>字段与当前值</th>
          <th>本跳核对与原始来源</th>
        </tr>
      </thead>
      <tbody>
        {byImportance(event.lineage, (l) => l.field).map((l) => (
          <tr key={l.field} data-field={l.field}>
            <td>
              <b>
                <Term text={fieldName(l.field)} raw={l.field} />
              </b>
              <div>
                {l.sensitive
                  ? "已隐藏"
                  : raw
                    ? (l.actual ?? "已隐藏")
                    : valueText(l.field, l.actual)}
              </div>
              <a
                className="trace-link"
                href={fieldUrl(view, focus ?? event.id, event.id, l.field)}
              >
                追溯字段
              </a>
            </td>
            <td>
              <div className="field-check">
                <Term
                  text={origins[l.origin]?.[0] ?? "未声明"}
                  raw={l.origin}
                />
                <State code={l.state} state={fieldState(l)} />
              </div>
              <FieldOrigin view={view} lineage={l} pick={pick} />
              <details>
                <summary>证据说明与直接依据</summary>
                <small>{sourceText[l.provenance.kind][1]}</small>
                {Object.entries(l.sources).map(([ref, value]) => {
                  const dot = ref.indexOf(".");
                  const field = ref.slice(dot + 1);
                  return (
                    <small key={ref}>
                      {source(view, ref.slice(0, dot))}
                      <Term text={fieldName(field)} raw={field} /> ·{" "}
                      {l.sensitive || value === "***"
                        ? "已隐藏"
                        : value == null
                          ? "缺失"
                          : raw
                            ? value
                            : valueText(field, value)}
                    </small>
                  );
                })}
              </details>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function explain(view: View, { lineage, outside, follows }: Hop) {
  if (lineage.sensitive) return "该字段的值已隐藏";
  if (lineage.transfer === "DRIFT") return "转交偏移，不能沿用原始来源证明";
  if (lineage.transfer === "MISSING") return "未见该字段的转交记录";
  if (lineage.state === "MISSING") return "直接依据缺失或不唯一";
  if (lineage.state === "PARAMETER_DRIFT")
    return `上一步是 ${valueText(lineage.field, Object.values(lineage.sources)[0])}，这里变成了 ${valueText(lineage.field, lineage.actual)}。本跳与直接依据不一致`;
  const listed = outside.map(
    ([id, field, value]) =>
      `${source(view, id)}${fieldName(field)} ${valueText(field, value)}`,
  );
  if (lineage.origin === "computed" && follows)
    return "由前面的内容算出，证据链平台只列出来源，不重新计算";
  if (listed.length)
    return (
      "来自" +
      listed.join("、") +
      (lineage.origin === "computed" ? "。只列出算式，不重新计算" : "")
    );
  if (follows) return "和上一步逐字相同";
  return lineage.state === "EXTERNAL_UNTRUSTED"
    ? "来自外部文字，不可信"
    : "它自己上报的，没有上游可比";
}

/** Follow one field from its first appearance to the request. */
export function Trail({ view }: { view: View }) {
  const start =
    view.proposals
      .map((p) => view.events.find((e) => e.id === p.id)!)
      .toSorted((a, b) => drift(b) - drift(a))
      .at(0) ?? view.events.findLast((e) => e.lineage?.length);
  const options = byImportance(start?.lineage ?? [], (l) => l.field).toSorted(
    (a, b) => Number(isDrift(b.state)) - Number(isDrift(a.state)),
  );
  const [picked, pick] = useState("");
  const field = picked || options[0]?.field;
  if (!start || !field) return null;
  const hops = trace(view, start, field);
  return (
    <section className="panel" aria-label="字段来源">
      <h2>这个字段从哪里来</h2>
      <div className="button-row" role="group" aria-label="字段">
        {options.map((l) => (
          <button
            key={l.field}
            className="choice"
            aria-pressed={l.field === field}
            onClick={() => pick(l.field)}
          >
            {fieldName(l.field)}{" "}
            {valueText(l.field, l.sensitive ? null : l.actual)}
          </button>
        ))}
      </div>
      <a
        className="trace-link"
        href={fieldUrl(view, start.id, start.id, field)}
      >
        查看完整字段依赖
      </a>
      <ol className="trail">
        {hops.map((hop) => (
          <li
            key={hop.event.id + "." + hop.lineage.field}
            className={isDrift(hop.lineage.state) ? "bad" : ""}
          >
            <b>
              {agentName(hop.event.agentId)} · {fieldName(hop.lineage.field)}：
              {valueText(
                hop.lineage.field,
                hop.lineage.sensitive ? null : hop.lineage.actual,
              )}
            </b>
            <small>
              #{hop.event.eventNo} {actionName(hop.event.action)}
            </small>
            <span>
              {explain(view, hop)}
              <br />
              {origins[hop.lineage.origin]?.[0] ?? "未声明"} ·{" "}
              {sourceText[hop.lineage.provenance.kind][0]}
            </span>
            <State code={hop.lineage.state} state={fieldState(hop.lineage)} />
          </li>
        ))}
      </ol>
    </section>
  );
}
const isDrift = (state: string) => state === "PARAMETER_DRIFT";
const drift = (e: Evidence) =>
  Number(!!e.lineage?.some((l) => isDrift(l.state)));
