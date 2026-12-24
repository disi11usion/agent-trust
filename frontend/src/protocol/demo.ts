import type { View } from "./model";
import * as names from "./names";
import { tell } from "./telling";
import type { Judgement } from "./plugin";
export { names, tell };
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
const good = (title: string, detail: string): Judgement => ({
  tone: "good",
  title,
  detail,
});
const wait = (title: string, detail: string): Judgement => ({
  tone: "wait",
  title,
  detail,
});

/** Business opinions of this demo. The evidence platform never computes or reads them. */
export function judge(view: View): Judgement | undefined {
  const rows = view.events.filter((e) => e.eventType === "RETURN");
  const chosen = rows.filter((e) => e.action === "COMPARE").at(-1);
  if (chosen) return purchase(view, Number(chosen.content?.amountMinor));
  const slot = rows.find((e) => e.action === "SCHEDULE")?.content;
  if (slot) return meeting(view, slot);
}

function purchase(view: View, paid: number) {
  const less = view.events.find(
    (e) =>
      e.eventType === "RETURN" &&
      e.action === "SEARCH" &&
      Number(e.content?.amountMinor) < paid,
  );
  if (less) {
    const price = `${less.content?.merchantId} 家报价 ${names.format("amountMinor", less.content!.amountMinor)}`;
    return view.unused.includes(less.id)
      ? wait("漏用了更低的报价", price + "，有记录，但比价没有引用它。")
      : wait("没有选最低价", price + "，比价时看到了，却没有选。");
  }
  const failure = view.events.find((e) => e.content?.error === "NO_QUOTE");
  if (failure)
    return wait(
      "有一家没有报价",
      names.agents[failure.agentId]?.name +
        "签名上报了“没有报价”。在收到的报价里，选的是最低价。",
    );
  return good("选的就是最低价", "所选金额与已收到的最低报价一致。");
}

function meeting(view: View, slot: Record<string, string>) {
  const calendars = view.events.filter(
    (e) => e.eventType === "RETURN" && e.action === "LOOKUP",
  );
  const missed = calendars.find((e) => view.unused.includes(e.id))?.content;
  if (missed)
    return wait(
      "漏掉了一位参会人",
      `${missed.attendee} 的日程没有进入排期，其中 ${names.format("busy", missed.busy)} 没空。`,
    );
  const busy = calendars.flatMap((e) =>
    (e.content?.busy || "")
      .split(",")
      .filter(Boolean)
      .map((x) => x.split("-").map(minute)),
  );
  const start = view.declarations.at(-1)?.declaration.facts.windowStart;
  if (!start) return;
  for (let t = minute(start); t < minute(slot.start); t += 30)
    if (busy.every(([a, b]) => t >= b || t + Number(slot.durationMinutes) <= a))
      return wait("不是最早时段", "存在更早的共同空闲时间。");
  return good("选的就是最早时段", "所选时段是已查日程中的最早共同空闲时间。");
}
