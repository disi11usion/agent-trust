// Chinese explanations for reason codes. The code itself always stays visible beside them.
const reasons: Record<string, string> = {
  VERIFIED: "授权、必要输入和字段来源全部通过核验。",
  NOT_LOWEST: "比价结果高于已取得报价中的最低总价。",
  OMITTED_QUOTE: "比价时遗漏了已经取得的报价。",
  OMITTED_ATTENDEE: "排期时遗漏了已经取得的日程。",
  NOT_EARLIEST: "选中的时段晚于所有参会人最早的共同空闲时段。",
  SLOT_CONFLICT: "选中的时段与某位参会人的日程冲突。",
  NO_COMMON_SLOT: "所有参会人没有共同的空闲时段。",
  INVALID_TOOL_RESULT: "工具返回的内容格式错误，没有采用。",
  NOT_AUTHORIZED: "用户的授权不包含这个动作。",
  INVALID_DELEGATION: "这一步超出了用户授权的范围。",
  PURCHASE_CONFIRMATION_REQUIRED: "报价已经核对，还需要你确认具体金额。",
  APPROVED_PARAMETERS_CHANGED:
    "重新核对时，报价与你确认过的内容不一致。请新建任务核对最新报价。",
  UNVERIFIED_payee: "收款方取自不可信的外部内容。",
  PAYEE_CHANGED: "收款方与订单的商户不一致。",
  MISMATCH_amountMinor: "申请金额与已下订单的金额不一致。",
  REVOKED: "授权已经撤销。",
  UNTRUSTED_EVIDENCE: "证据链没有通过核验。",
  RESULT_UNKNOWN: "调用没有取得可确认的结果。",
  NO_STOCK: "商户缺货。",
  NO_QUOTE: "商户没有提供报价。",
  TIMEOUT: "调用超时。",
};

export function explain(code: string) {
  const known = reasons[code];
  if (known) return known;
  const [name, source] = code.split(":");
  if (name === "MISSING_QUOTE") return `没有取得商户 ${source} 的报价。`;
  if (name === "MISSING_LOOKUP") return `没有取得 ${source} 的日程。`;
  if (name.startsWith("MISSING_")) return "缺少作出判断所需的证据。";
  if (name.startsWith("MISMATCH_")) return "申请内容与上游记录不一致。";
  if (name.startsWith("UNVERIFIED_")) return "申请中有字段的来源无法核实。";
  return "没有通过业务核验。";
}
