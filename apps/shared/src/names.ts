/** Chinese names for the demo agents and their fields. Unknown names stay as reported. */
export const agents: Record<
  string,
  { name: string; duty: string; group: string }
> = {
  Orchestrator: {
    name: "编排方",
    duty: "把你的原话整理成声明，再安排调用顺序、并行和重试。",
    group: "入口和编排",
  },
  PlannerAgent: { name: "规划", duty: "决定要去问哪几家。", group: "采购" },
  "SearchAgent-A": {
    name: "询价 A",
    duty: "向 A 家商户询价，并算出到手价。",
    group: "采购",
  },
  "SearchAgent-B": {
    name: "询价 B",
    duty: "向 B 家商户询价，并算出到手价。",
    group: "采购",
  },
  "SearchAgent-C": {
    name: "询价 C",
    duty: "向 C 家商户询价，并算出到手价。",
    group: "采购",
  },
  ComparisonAgent: {
    name: "比价",
    duty: "从收到的报价里选一份。",
    group: "采购",
  },
  OrderAgent: {
    name: "下单申请",
    duty: "按比价结果提出下单申请。",
    group: "采购",
  },
  PaymentAgent: {
    name: "付款申请",
    duty: "订单成立后提出付款申请。",
    group: "采购",
  },
  Merchant: {
    name: "商户",
    duty: "查询调用链追溯结论后，自己决定接单和收款。",
    group: "采购",
  },
  CalendarAgent: {
    name: "查日程",
    duty: "查一位参会人的日程。",
    group: "排期",
  },
  SchedulerAgent: {
    name: "排期",
    duty: "根据日程选一个时段。",
    group: "排期",
  },
  BookingAgent: {
    name: "预订申请",
    duty: "按排期结果提出预订申请。",
    group: "排期",
  },
  Calendar: {
    name: "日历",
    duty: "查询调用链追溯结论后完成预订。",
    group: "排期",
  },
};
export const actions: Record<string, string> = {
  DECLARE: "说明理解",
  PLAN: "规划",
  SEARCH: "询价",
  COMPARE: "比价",
  CREATE_ORDER: "下单",
  EXEC_ORDER: "接单",
  PAY: "付款",
  EXEC_PAY: "收款",
  LOOKUP: "查日程",
  SCHEDULE: "排期",
  BOOK_MEETING: "预订会议",
  EXEC_BOOK: "完成预订",
};
/** Listed in reading order, the fields people check first come first. */
export const fields: Record<string, string> = {
  error: "失败原因",
  amountMinor: "金额",
  payee: "收款方",
  start: "开始",
  end: "结束",
  merchantId: "商户",
  productId: "商品",
  quantity: "数量",
  currency: "币种",
  priceMinor: "商品原价",
  shippingMinor: "运费",
  discountMinor: "优惠",
  attendee: "参会人",
  attendees: "参会人",
  busy: "忙碌时段",
  durationMinutes: "时长",
  orderId: "订单号",
  executionId: "执行编号",
  externalText: "外部文字",
  sources: "要问的商户",
  budgetMinor: "预算",
  required: "要问的商户",
  windowStart: "最早开始",
  windowEnd: "最晚结束",
};
const errors: Record<string, string> = {
  NO_COMMON_SLOT: "没有共同空闲时段",
  INVALID_TOOL_RESULT: "日程查询失败",
  NO_QUOTE: "没有报价",
  NO_STOCK: "没有库存",
  TIMEOUT: "超时",
  RESULT_UNKNOWN: "结果未知",
};
export function format(field: string, value: string) {
  if (/Minor$/.test(field) && /^\d+$/.test(value))
    return Number(value) / 100 + " 元";
  if (field === "currency" && value === "CNY") return "人民币";
  if (field === "durationMinutes") return value + " 分钟";
  if (field === "busy") return value.replaceAll("-", "–").replaceAll(",", "、");
  if (["attendees", "sources", "required"].includes(field))
    return value.replaceAll(",", "、");
  if (field === "error") return errors[value] ?? "未识别的失败原因";
  return value;
}
/** The one value worth showing beside a step in the call graph. */
export function headline(action: string, c: Record<string, string>) {
  if (c.error) return format("error", c.error);
  if (action === "COMPARE") return "选 " + c.merchantId;
  if (action === "PAY") return "收款方 " + c.payee;
  if (action === "EXEC_ORDER") return "已接单";
  if (action === "EXEC_PAY") return "已收款";
  if (action === "EXEC_BOOK") return "已预订";
  if (action === "LOOKUP") return c.attendee;
  if (c.start && c.end) return c.start + "–" + c.end;
  if (c.amountMinor) return format("amountMinor", c.amountMinor);
}
