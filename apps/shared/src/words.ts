import type { Data, Lineage, Evidence, Proposal } from "./model";
import { demo } from "./plugin";

const names = demo?.names;
export const agentName = (id: string) =>
  id === "USER" ? "你" : (names?.agents[id]?.name ?? id);
export const actionName = (key: string) => names?.actions[key] ?? key;
export const fieldName = (key: string) => names?.fields[key] ?? key;
export const valueText = (field: string, value?: string | null) =>
  value == null ? "已隐藏" : (names?.format(field, value) ?? value);
export const headline = (e: Evidence) =>
  e.content && (names?.headline(e.action, e.content) ?? e.content.error);
/** Fields people check first come first, unknown fields keep their order at the end. */
export function byImportance<T>(rows: T[], field: (row: T) => string) {
  const order = Object.keys(names?.fields ?? {});
  const rank = (row: T) => (order.indexOf(field(row)) + 1 || 999) as number;
  return rows.toSorted((a, b) => rank(a) - rank(b));
}

export const kinds: Data = {
  declare: "声明",
  query: "查询",
  decide: "决策",
  propose: "申请",
  execute: "执行",
};
export const reasons: Data = {
  VERIFIED: "证据完整、来源可查、操作在授权范围内",
  CONFIRMATION_REQUIRED: "证据已通过，执行前需要你再确认",
  UNTRUSTED_EVIDENCE: "签名、事件链或契约没有通过核验",
  REVOKED: "授权已经撤销或过期",
  ENDED: "本次运行已经结束",
  EXECUTION_CONFLICT: "执行回执互相矛盾",
  PARAMETER_DRIFT: "参数或执行绑定不一致，具体位置见证据",
  NOT_AUTHORIZED: "你没有授权这个动作",
  UNDECLARED_UPSTREAM: "使用了契约没有声明的上游",
  LIMIT_EXCEEDED: "超出你授权的上限",
  EXECUTION_LIMIT: "超出你授权的执行次数",
  INCOMPLETE: "还有调用没有交代清楚",
};
/** Trace conclusions describe the call chain only. They are not opinions about the purchase. */
export function conclusion({ assessment, canConfirm }: Proposal) {
  if (assessment.value === "TRUSTED")
    return { tone: "good", label: "可信" } as const;
  if (canConfirm || assessment.value === "NEEDS_APPROVAL")
    return { tone: "wait", label: "等你确认" } as const;
  if (assessment.value === "INCOMPLETE")
    return { tone: "wait", label: "证据不完整" } as const;
  return { tone: "bad", label: "不可信" } as const;
}
type Label = { tone: "good" | "bad" | "wait" | "neutral"; label: string };
const label = (tone: Label["tone"], text: string): Label => ({
  tone,
  label: text,
});
const unknown = (code: string) => label("neutral", code || "未声明");
const fieldStates: Record<string, Label> = {
  VERIFIED: label("good", "与直接依据一致"),
  DECLARED: label("neutral", "智能体声明"),
  PARAMETER_DRIFT: label("bad", "发生偏移"),
  EXTERNAL_UNTRUSTED: label("wait", "外部文字"),
  MISSING: label("bad", "来源缺失"),
};
const callStates: Record<string, Label> = {
  MATCHED: label("good", "一致"),
  EXECUTED: label("good", "本次已交回执"),
  REQUEST_RECEIPTED: label("neutral", "其他尝试已有回执，本次无独立回执"),
  REVIEWED: label("neutral", "已查询，未收到回执"),
  PENDING: label("wait", "等待结果"),
  AWAITING_RECEIPT: label("wait", "等待回执"),
  UNKNOWN: label("bad", "到期无结果"),
  UNREPORTED: label("bad", "没有上报"),
  UNCONFIRMED: label("bad", "没有确认"),
  CONFLICT: label("bad", "内容不一致"),
};
const auditStates: Record<string, Label> = {
  MATCH: label("good", "一致"),
  MISSING: label("bad", "对方账本里没有"),
  EXTRA: label("bad", "没有收到这份回执"),
};
export function fieldState(l: Lineage) {
  if (l.state !== "VERIFIED") return fieldStates[l.state] ?? unknown(l.state);
  if (l.origin === "witnessed") return label("good", "与签名回执一致");
  if (l.origin === "selected") return label("good", "与选中结果一致");
  const ref = Object.keys(l.sources)[0] ?? "";
  if (ref.startsWith("input.")) return label("good", "与调用参数一致");
  if (ref.startsWith("self.")) return label("good", "与本次字段一致");
  return label("good", "与上游一致");
}
export const callState = (code = "") => callStates[code] ?? unknown(code);
export const auditState = (code: string) => auditStates[code] ?? unknown(code);

export const origins: Record<string, [string, string]> = {
  copied: ["原样转交", "和来源逐字比较，不同就是偏移"],
  selected: ["从多份里选一份", "和被选中的那份逐字比较"],
  computed: ["自己算出来的", "列出用到的字段，不复算"],
  witnessed: ["对方签名的回执", "和签名回执核对"],
  generated: ["自己产生的", "只记录"],
  external: ["外部文字", "标为不可信来源"],
};
