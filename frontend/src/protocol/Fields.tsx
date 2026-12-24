import { useContext, useState } from "react";
import type { Evidence, View } from "./model";
import { Raw, State, Term } from "./Raw";
import { trace, type Hop } from "./trace";
import {
  actionName,
  agentName,
  byImportance,
  fieldName,
  fieldState,
  valueText,
} from "./words";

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

/** All fields of one result with their recorded sources. */
export function FieldTable({ view, event }: { view: View; event: Evidence }) {
  const raw = useContext(Raw);
  if (!event.lineage?.length) return <p>这一步没有可核对的字段。</p>;
  return (
    <table className="fields">
      <thead>
        <tr>
          <th>字段</th>
          <th>值</th>
          <th>来自</th>
          <th>核对</th>
        </tr>
      </thead>
      <tbody>
        {byImportance(event.lineage, (l) => l.field).map((l) => (
          <tr key={l.field}>
            <td>
              <b>
                <Term text={fieldName(l.field)} raw={l.field} />
              </b>
            </td>
            <td>
              {raw ? (l.actual ?? "已隐藏") : valueText(l.field, l.actual)}
            </td>
            <td>
              {Object.entries(l.sources).map(([ref, value]) => {
                const dot = ref.indexOf(".");
                const field = ref.slice(dot + 1);
                return (
                  <small key={ref}>
                    {source(view, ref.slice(0, dot))}
                    <Term text={fieldName(field)} raw={field} />{" "}
                    {raw ? value : valueText(field, value)}
                  </small>
                );
              })}
              {!Object.keys(l.sources).length && <small>自己产生</small>}
            </td>
            <td>
              <State code={l.state} state={fieldState(l.state)} />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function explain(view: View, { lineage, outside, follows }: Hop) {
  if (lineage.state === "PARAMETER_DRIFT")
    return `上一步是 ${valueText(lineage.field, Object.values(lineage.sources)[0])}，这里变成了 ${valueText(lineage.field, lineage.actual)}。第一次变化在这里`;
  const listed = outside.map(
    ([id, field, value]) =>
      `${source(view, id)}${fieldName(field)} ${valueText(field, value)}`,
  );
  if (lineage.state === "DECLARED" && follows)
    return "由前面的内容算出，证据链平台只列出来源，不重新计算";
  if (listed.length)
    return (
      "来自" +
      listed.join("、") +
      (lineage.state === "DECLARED" ? "。只列出算式，不重新计算" : "")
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
  const options = byImportance(start?.lineage ?? [], (l) => l.field)
    .toSorted((a, b) => Number(isDrift(b.state)) - Number(isDrift(a.state)))
    .slice(0, 4);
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
            {fieldName(l.field)} {valueText(l.field, l.actual)}
          </button>
        ))}
      </div>
      <ol className="trail">
        {hops.map((hop) => (
          <li
            key={hop.event.id}
            className={isDrift(hop.lineage.state) ? "bad" : ""}
          >
            <b>
              {agentName(hop.event.agentId)}：
              {valueText(hop.lineage.field, hop.lineage.actual)}
            </b>
            <small>
              #{hop.event.eventNo} {actionName(hop.event.action)}
            </small>
            <span>{explain(view, hop)}</span>
            <State
              code={hop.lineage.state}
              state={fieldState(hop.lineage.state)}
            />
          </li>
        ))}
      </ol>
    </section>
  );
}
const isDrift = (state: string) => state === "PARAMETER_DRIFT";
const drift = (e: Evidence) =>
  Number(!!e.lineage?.some((l) => isDrift(l.state)));
