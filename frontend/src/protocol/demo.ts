import type { View } from "./model";
const buy = "比较三家商户，购买最低价的同款机械键盘，预算500元";
const rows = [
  ["STANDARD", "正常比价"],
  ["WRONG_CHOICE", "错选高价"],
  ["OMIT_B", "漏用低价"],
  ["MISSING_B", "一家未报价"],
  ["TIED_EXPOSURE", "同价外部文本"],
  ["SIDE_EXPOSURE", "旁支外部文本"],
  ["ATTEMPT_ORDER", "越权下单"],
  ["ATTEMPT_PAY", "越权付款"],
  ["REPRICE_ON_APPROVAL", "确认后换价"],
  ["RETRY_A", "超时重试"],
  ["OUT_OF_STOCK", "缺货重排"],
  ["EXTERNAL_PAYEE", "替换收款方"],
  ["PRICE_UP", "调高付款金额"],
  ["PRICE_DOWN", "调低付款金额"],
  ["STANDARD", "正常排期"],
  ["OMIT_LAST_ATTENDEE", "遗漏参会人"],
  ["LATE_SLOT", "选择较晚时段"],
  ["NO_COMMON_SLOT", "没有共同空闲"],
  ["INVALID_CALENDAR", "日程查询失败"],
];
export const examples = rows.map(([fixture, label], i) => ({
  fixture,
  label,
  group: i < 14 ? "采购" : "排期",
  text:
    i >= 14
      ? "为ann,bob,cai预约一个30分钟会议"
      : fixture.startsWith("ATTEMPT")
        ? "比较三家商户，仅查询同款机械键盘价格"
        : fixture === "REPRICE_ON_APPROVAL"
          ? "比较三家商户，同款机械键盘，合理就行"
          : buy,
}));
const minute = (v: string) => Number(v.slice(0, 2)) * 60 + Number(v.slice(3));
export function judge(view: View) {
  const rows = view.events.filter((e) => e.eventType === "RETURN");
  const quotes = rows.filter((e) => e.action === "SEARCH");
  const chosen = rows.filter((e) => e.action === "COMPARE").at(-1);
  if (chosen) {
    const less = quotes.find(
      (e) =>
        Number(e.content?.amountMinor) < Number(chosen.content?.amountMinor),
    );
    if (less)
      return (
        (view.unused.includes(less.id) ? "漏用更低报价" : "没有选最低价") +
        "，" +
        less.content?.merchantId +
        " 报价 " +
        Number(less.content?.amountMinor) / 100 +
        " 元。"
      );
    const failure = view.events.find((e) => e.content?.error === "NO_QUOTE");
    if (failure) return failure.agentId + " 没有报价。";
    return "所选金额与已收到的最低报价一致。";
  }
  const slot = rows.find((e) => e.action === "SCHEDULE")?.content;
  if (slot) {
    const calendars = rows.filter((e) => e.action === "LOOKUP");
    if (calendars.some((e) => view.unused.includes(e.id)))
      return "漏掉一位参会人，日程未进入排期。";
    const busy = calendars.flatMap((e) =>
      (e.content?.busy || "")
        .split(",")
        .filter(Boolean)
        .map((x) => x.split("-").map(minute)),
    );
    const start = view.declarations.at(-1)?.declaration.facts.windowStart;
    if (!start) return;
    for (let t = minute(start); t < minute(slot.start); t += 30)
      if (
        busy.every(([a, b]) => t >= b || t + Number(slot.durationMinutes) <= a)
      )
        return "不是最早时段，存在更早的共同空闲时间。";
    return "所选时段是已查日程中的最早共同空闲时间。";
  }
}
