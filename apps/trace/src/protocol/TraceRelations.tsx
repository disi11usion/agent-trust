import type { ReactNode } from "react";
import { focusGrant } from "../../../shared/src/authorization";
import { agentName } from "../../../shared/src/words";
import type {
  EventReport,
  Evidence,
  RelationKind,
} from "../../../shared/src/model";

const labels: Record<RelationKind, string> = {
  REQUEST_CONTEXT: "任务原文",
  AUTHORIZATION: "声明与授权",
  RUN: "运行凭证",
  CONFIRMS: "直接确认的申请",
  INVOCATION: "调用",
  RETRY_OF: "重试前的尝试",
  DELEGATION_PARENT: "上级授权",
  CREDENTIAL_USED: "委派凭证",
  INPUT_RECEIVED: "输入接收",
  CONTEXT_OBSERVED: "上下文观察",
  PROVIDED: "已转交",
  UNUSED: "提供但未用",
  DATA: "使用",
  DECISION: "决策输入",
  SELECTED: "已选中",
  EXECUTION: "执行申请",
  EXECUTION_BASIS: "执行依据",
  QUERY: "查询的申请",
  ACKNOWLEDGEMENT: "确认登记",
  CONFLICT: "涉及申请",
};

export function TraceRelations({
  view: v,
  event: e,
  jump,
}: {
  view: EventReport;
  event: Evidence;
  jump: (x: Evidence) => ReactNode;
}) {
  const t = v.backwardTrace;
  const links = new Map<string, string[]>();
  for (const edge of t.relations) {
    if (edge.target !== e.id) continue;
    links.set(edge.source, [
      ...(links.get(edge.source) ?? []),
      labels[edge.kind],
    ]);
  }
  const omitted = t.relations.filter(
    (r) => r.kind === "UNUSED" && r.source === e.id,
  );
  return (
    <>
      {focusGrant(v)?.unused.includes(e.id) && (
        <div>
          <dt>本版授权</dt>
          <dd>未引用此结果</dd>
        </div>
      )}
      {omitted.map((r) => (
        <div key={r.target}>
          <dt>提供但未用</dt>
          <dd>
            {jump(v.events.find((x) => x.id === r.target)!)} 未声明使用此结果
          </dd>
        </div>
      ))}
      {Array.from(links, ([id, names]) => {
        const x = v.events.find((y) => y.id === id)!;
        return (
          <div key={id}>
            <dt>{names.join("、")}</dt>
            <dd>
              {jump(x)} · {agentName(x.agentId)}
            </dd>
          </div>
        );
      })}
    </>
  );
}
