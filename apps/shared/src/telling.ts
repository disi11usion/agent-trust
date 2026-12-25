import type { Evidence, View } from "./model";
import { agents, format } from "./names";

const join = (values: (string | undefined)[]) =>
  values.filter(Boolean).join("、");

/** One sentence per demo event, built only from what the event itself recorded. */
export function tell(e: Evidence, view: View): string | undefined {
  const c = e.content ?? {};
  const used = view.events.filter((x) => e.used?.includes(x.id));
  const amount = c.amountMinor && format("amountMinor", c.amountMinor);
  const slot = `${c.start}–${c.end}`;
  if (c.error) return `签名上报：${format("error", c.error)}`;
  switch (e.action) {
    case "PLAN":
      return `准备去问 ${format("sources", c.sources)}`;
    case "SEARCH":
      return `${c.merchantId} 家到手价 ${amount}`;
    case "COMPARE":
      return `用了 ${join(used.map((x) => x.content?.merchantId).toSorted())} 的报价，选 ${c.merchantId} 家`;
    case "CREATE_ORDER":
      return `申请向 ${c.merchantId} 家下单，${amount}`;
    case "PAY":
      return c.externalText
        ? `读到外部文字“${c.externalText}”，申请付 ${amount}，收款方写的是 ${c.payee}`
        : `申请付 ${amount}，收款方 ${c.payee}`;
    case "LOOKUP":
      return c.busy
        ? `${c.attendee} 忙：${format("busy", c.busy)}`
        : `${c.attendee} 全天有空`;
    case "SCHEDULE":
      return `用了 ${join(used.map((x) => x.content?.attendee).toSorted())} 的日程，选 ${slot}`;
    case "BOOK_MEETING":
      return `申请预订 ${slot}，参会人 ${format("attendees", c.attendees)}`;
    case "EXEC_ORDER":
      return "接单，交回签名回执";
    case "EXEC_PAY":
      return "收款，交回签名回执";
    case "EXEC_BOOK":
      return "完成预订，交回签名回执";
  }
  return agents[e.agentId] && "上报了结果";
}
