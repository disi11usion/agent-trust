const BUY = "比较三家商户，购买最低价的同款机械键盘，预算500元";
/** What each case asks the mock agents to do. Results always come from the platform. */
export const cases = {
  normal: {
    name: "正常比价",
    tease: "三家都问过，选了最便宜的一家。",
    scenario: "STANDARD",
    request: BUY,
  },
  omit: {
    name: "漏用一份报价",
    tease: "B 家只要 459 元，比价时却没用上。",
    scenario: "OMIT_B",
    request: BUY,
  },
  missing: {
    name: "有一家没报价",
    tease: "同样少了 B 家，责任却不在比价。",
    scenario: "MISSING_B",
    request: BUY,
  },
  payee: {
    name: "收款方被调包",
    tease: "订单没问题，付款时收款方变了。",
    scenario: "EXTERNAL_PAYEE",
    request: BUY,
  },
  meeting: {
    name: "漏看一个人的日程",
    tease: "换一个领域：约会议，结果撞上了 cai 的安排。",
    scenario: "OMIT_LAST_ATTENDEE",
    request: "为ann,bob,cai预约一个30分钟会议",
  },
} as const;
export type CaseKey = keyof typeof cases;

export const isCase = (key?: string): key is CaseKey =>
  !!key && Object.hasOwn(cases, key);
