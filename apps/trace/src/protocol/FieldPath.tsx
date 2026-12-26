import { Link } from "react-router";
import {
  fieldUrl,
  issueText,
  type FieldItem,
  type Subgraph,
} from "../../../shared/src/fieldGraph";
import type { EventReport } from "../../../shared/src/model";
import { agentName, fieldName, valueText } from "../../../shared/src/words";
import { eventTitle, traceUrl } from "./ExecutionPoints";
import { positionText } from "./FieldCanvas";
import { sourceText } from "./FieldOrigin";

// Keep parallel inputs together. Only the full graph draws individual dependency edges.
export function FieldPath({
  view,
  field,
  graph,
}: {
  view: EventReport;
  field: string;
  graph?: Subgraph;
}) {
  const name = fieldName(field);
  if (!graph) return <p role="alert">无法核对{name}的来源，请查看字段原件。</p>;
  const items = [...graph.items.values()];
  const groups = new Map<string, FieldItem[]>();
  for (const n of items.toSorted(
    (a, b) => graph.levels.get(b.id)! - graph.levels.get(a.id)!,
  )) {
    const input = n.inputs.length === 1 ? n.inputs[0] : undefined;
    // A matched witness already shows the identical field at this event.
    if (
      n !== graph.root &&
      input?.kind === "WITNESSED_BY" &&
      input.meaning === "MATCHED" &&
      graph.items.get(input.source)?.field === n.field
    )
      continue;
    const key = JSON.stringify([
      graph.levels.get(n.id),
      n.eventId,
      n.agentId,
      positionText(n),
    ]);
    const row = groups.get(key) ?? [];
    row.push(n);
    groups.set(key, row);
  }
  const problems = [...new Set(graph.issues.map((i) => issueText[i.reason]))];
  const computed = items.some((n) => n.line?.origin === "computed");
  return (
    <section className="field-path" aria-labelledby="path-title">
      <h2 id="path-title">{name}从哪里来</h2>
      {problems.length > 0 && (
        <p className="bad">{problems.join("、")}。上游仅供对照。</p>
      )}
      <ol>
        {[...groups.values()].map((row) => {
          const first = row[0];
          return (
            <li key={first.id}>
              <Link to={traceUrl(view, first.eventId)}>
                #{first.event.eventNo}{" "}
                {first.position === "OUTPUT"
                  ? eventTitle(first.event)
                  : agentName(first.agentId)}
              </Link>
              <span>{positionText(first)}</span>
              <div>
                {row.map((n) => (
                  <strong key={n.id}>
                    {n.field !== field && fieldName(n.field) + " "}
                    {n.sensitive ? "已隐藏" : valueText(n.field, n.value)}
                  </strong>
                ))}
              </div>
            </li>
          );
        })}
      </ol>
      <small>
        {sourceText[graph.root.line!.provenance.kind][0]}
        {computed && " · 平台未核验计算公式"}
      </small>
      <Link
        className="trace-link"
        to={fieldUrl(view, view.currentEventId, view.currentEventId, field)}
      >
        查看完整{name}依赖
      </Link>
    </section>
  );
}
