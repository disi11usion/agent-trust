import { useContext } from "react";
import { fieldUrl } from "../../../shared/src/fieldGraph";
import { FieldOrigin, sourceText } from "./FieldOrigin";
import type { Evidence, View } from "../../../shared/src/model";
import { Raw, State, Term } from "../../../shared/src/Raw";
import {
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
