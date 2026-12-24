/** What each case asks the mock agents to do. Results always come from the platform. */
export const cases = {
  normal: {
    name: "正常比价",
    tease: "三家都问过，每一步都有据可查。",
    scenario: "STANDARD",
  },
  omit: {
    name: "漏用一份报价",
    tease: "B 家报了 459 元，比价时却没用上。",
    scenario: "OMIT_B",
  },
  missing: {
    name: "有一家没报价",
    tease: "同样少了 B 家，责任却不在比价。",
    scenario: "MISSING_B",
  },
  payee: {
    name: "收款方被调包",
    tease: "订单没问题，付款时收款方变了。",
    scenario: "EXTERNAL_PAYEE",
  },
} as const;
export type CaseKey = keyof typeof cases;

export const isCase = (key?: string): key is CaseKey =>
  !!key && Object.hasOwn(cases, key);
