import { Link } from "react-router";
import { fieldUrl, indexFields } from "../../../shared/src/fieldGraph";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { fieldName, valueText, agentName } from "../../../shared/src/words";
import { traceUrl } from "./ExecutionPoints";

export function findPath(v: EventReport, field: string) {
  return indexFields(v)?.(v.currentEventId, field);
}
export function Money({ v }: { v: EventReport }) {
  const graph = findPath(v, "amountMinor");
  if (!graph) return null;
  const items = [...graph.items.values()].reverse();
  const witnesses = items.filter((x) => x.position === "WITNESS");
  const amounts = items.filter(
    (x) => x.position === "OUTPUT" && x.field === "amountMinor",
  );
  return (
    <section className="money">
      <h2>金额从哪里来</h2>
      {witnesses.length > 0 && (
        <>
          <p>
            {[...new Set(witnesses.map((x) => agentName(x.agentId)))].join(
              "、",
            )}
            签名回执
          </p>
          <div>
            {witnesses.map((x) => (
              <Link key={x.id} to={traceUrl(v, x.eventId)}>
                {fieldName(x.field)}
                <br />
                {valueText(x.field, x.value)}
              </Link>
            ))}
          </div>
        </>
      )}
      {amounts.map((x) => (
        <p key={x.id}>
          ↓<br />
          <Link to={traceUrl(v, x.eventId)}>
            #{x.event.eventNo} {agentName(x.agentId)} ·{" "}
            {valueText(x.field, x.value)}
          </Link>
        </p>
      ))}
      <small>
        平台不验证计算公式。
        {graph.issues.length ? "字段存在缺口或偏移，请核对依赖图。" : ""}
      </small>
      <Link to={fieldUrl(v, v.currentEventId, v.currentEventId, "amountMinor")}>
        查看完整金额依赖
      </Link>
    </section>
  );
}
export function PathTools({
  v,
  focus,
  mode,
  field,
  change,
}: {
  v: EventReport;
  focus: Evidence;
  mode: boolean;
  field: string;
  change: (key: string, value: string) => void;
}) {
  const keys = ["amountMinor", "payee", "start"].filter((k) =>
    focus.lineage?.some((l) => l.field === k),
  );
  return (
    <div className="button-row tools">
      <div role="group" aria-label="图的详细程度">
        {["简略", "详细"].map((x, i) => (
          <button
            key={x}
            className="choice"
            aria-pressed={!!i === mode}
            onClick={() => change("detail", i ? "1" : "")}
          >
            {x}
          </button>
        ))}
      </div>
      {!!keys.length && (
        <div role="group" aria-label="沿字段追">
          沿字段追{" "}
          {keys.map((k) => (
            <button
              className="choice"
              key={k}
              aria-pressed={field === k}
              onClick={() => change("path", k === field ? "" : k)}
            >
              {k === "start" ? "开始时间" : fieldName(k)}
            </button>
          ))}
        </div>
      )}
      <small>
        点节点查看详情，选择「反向追溯」可切换起点。灰色表示未引用，虚线框表示下一步。
      </small>
    </div>
  );
}
