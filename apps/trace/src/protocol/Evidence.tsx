import type { Evidence, View } from "../../../shared/src/model";
import { useContext } from "react";
import { Raw } from "../../../shared/src/Raw";
import { actionName, agentName } from "../../../shared/src/words";

const types: Record<string, string> = {
  REQUEST: "补充或重发原文",
  RETRY: "重试",
  CONFLICT: "回执冲突",
  ROOT: "保存原话",
  DECLARE: "入口声明",
  AUTHORIZE: "授权",
  SUBGRANT: "权限委派",
  RECEIVED: "签收输入",
  OBSERVED: "观察上下文",
  DELEGATE: "委托运行",
  ACCEPT: "登记调用",
  DECISION: "决策",
  INGEST: "收到外部数据",
  RETURN: "上报结果",
  FAILURE: "上报失败",
  ACK: "确认收到",
  EXEC_REQ: "提出申请",
  VERDICT: "查询追溯结论",
  EXEC_RESULT: "执行回执",
  RECONFIRM: "再次确认",
  REVOKE: "撤销授权",
  END: "运行结束",
};
export const typeText = (type: string) => types[type] ?? type;

/** Who left this evidence, who signed it and what it follows. */
export function EvidenceRecord({
  view,
  event,
}: {
  view: View;
  event: Evidence;
}) {
  const raw = useContext(Raw);
  const numbers = new Map(view.events.map((e) => [e.id, e.eventNo]));
  const upstream = view.edges
    .filter((x) => x.target === event.id && numbers.has(x.source))
    .map((x) => "#" + numbers.get(x.source));
  const rows = [
    ["事件", `#${event.eventNo} ${typeText(event.eventType)}`],
    ["执行者", agentName(event.agentId)],
    [
      "谁签的",
      !event.messageSigner
        ? "证据链平台记录并签名"
        : event.eventType === "VERDICT"
          ? `${agentName(event.messageSigner)}签名查询，证据链平台签发结论`
          : `${agentName(event.messageSigner)}先签，证据链平台入链时再签`,
    ],
    ["上游", [...new Set(upstream)].join("、") || "无，这是第一个事件"],
    ["摘要", event.eventHash],
  ];
  if (raw)
    rows.push(
      ["eventType", event.eventType],
      ["action", event.action],
      ["agentId", event.agentId],
      ["sourceType", event.sourceType],
    );
  else
    rows.splice(2, 0, [
      "动作",
      types[event.action] ?? actionName(event.action),
    ]);
  return (
    <dl className="record">
      {rows.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}
