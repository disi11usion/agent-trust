import { positionText, relation } from "./FieldCanvas";
import {
  issueText,
  type FieldItem,
  type Subgraph,
} from "../../../shared/src/fieldGraph";
import { FieldOrigin, sourceText } from "./FieldOrigin";
import type { EventReport } from "../../../shared/src/model";
import {
  actionName,
  agentName,
  fieldName,
  fieldState,
  valueText,
  origins,
} from "../../../shared/src/words";
type Pick = (id: string) => void;
export function FieldInfo({
  view,
  graph,
  item,
  choose,
  inspect,
  raw,
}: {
  view: EventReport;
  graph: Subgraph;
  item: FieldItem;
  choose: Pick;
  inspect: Pick;
  raw: boolean;
}) {
  const { line, event, inputs } = item;
  const detail =
    line?.origin === "computed" && !graph.issues.length
      ? "计算输入具备对应证据，平台未核验业务计算公式。"
      : item.position === "FAILURE"
        ? "该错误码来自已签名的失败结果。是否收到确认请查看该次调用。"
        : item.position === "WITNESS"
          ? "工具回执经签名和调用绑定核验，保存在这份结果中。"
          : item.position === "PARAMETER"
            ? "调用方签署的参数，无法据此证明业务事实。"
            : line
              ? sourceText[line.provenance.kind][1]
              : "";
  return (
    <section className="panel" id="field-info">
      <div className="field-facts">
        <h2>
          {fieldName(item.field)} · {positionText(item)}
        </h2>
        <label>
          查看节点
          <select value={item.id} onChange={(e) => choose(e.target.value)}>
            {[...graph.items.values()].map((n) => (
              <option key={n.id} value={n.id}>
                #{n.event.eventNo} {fieldName(n.field)} · {positionText(n)} ·{" "}
                {agentName(n.agentId)}
              </option>
            ))}
          </select>
        </label>
        <dl className="record">
          <div>
            <dt>字段名</dt>
            <dd>{item.field}</dd>
          </div>
          <div>
            <dt>当前值</dt>
            <dd>
              {item.sensitive
                ? "已隐藏"
                : raw
                  ? item.value
                  : valueText(item.field, item.value)}
              {item.position === "FAILURE" && !item.sensitive && !raw && (
                <small>
                  签名原码 <code>{item.value}</code>
                </small>
              )}
            </dd>
          </div>
          <div>
            <dt>主体</dt>
            <dd>
              {agentName(item.agentId)} · {item.agentId}
            </dd>
          </div>
          <div>
            <dt>动作</dt>
            <dd>
              {actionName(event.action)} · {event.action}
            </dd>
          </div>
          {line && (
            <>
              <div>
                <dt>产生方式</dt>
                <dd>
                  {origins[line.origin]?.[0] ?? "未声明"} · {line.origin}
                </dd>
              </div>
              <div>
                <dt>本跳核对</dt>
                <dd>
                  {fieldState(line).label} {raw && line.state}
                </dd>
              </div>
              <div>
                <dt>原始来源</dt>
                <dd>
                  <FieldOrigin view={view} lineage={line} pick={inspect} />
                </dd>
              </div>
            </>
          )}
        </dl>
        <button className="jump" onClick={() => inspect(event.id)}>
          查看所属证据 #{event.eventNo}
        </button>
        <p>{detail}</p>

        {item.issues.map((issue, i) => (
          <p key={i} className="bad">
            {issue.reference} · {issueText[issue.reason]}{" "}
            {issue.sourceEventId && (
              <button
                className="jump"
                onClick={() => inspect(issue.sourceEventId!)}
              >
                查看相关证据
              </button>
            )}
          </p>
        ))}
      </div>
      <div className="field-inputs">
        <h2>直接依赖 · {inputs.length}</h2>
        {!inputs.length && (
          <small>
            {item.issues.length
              ? "缺少可定位的直接依据。"
              : line?.origin === "undeclared"
                ? "未声明更早来源。"
                : "已到达当前证据边界。"}
          </small>
        )}
        {inputs.map((edge) => {
          const n = graph.items.get(edge.source)!;
          return (
            <div className="input-link" key={edge.source + edge.reference}>
              <button className="jump" onClick={() => choose(n.id)}>
                #{n.event.eventNo} {fieldName(n.field)} · {agentName(n.agentId)}
              </button>
              <small>
                {edge.reference} · {relation(edge)}{" "}
                {edge.transfer &&
                  {
                    MATCHED: " · 转交一致",
                    DRIFT: " · 转交偏移",
                    MISSING: " · 未见转交",
                  }[edge.transfer]}
              </small>
            </div>
          );
        })}
      </div>
    </section>
  );
}
