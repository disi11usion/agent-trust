/** What each case asks the mock agents to do. Results always come from the platform. */
export const cases = {
  normal: {
    name: "正常比价",
    tease: "三家都问过，每一步都有据可查。",
    scenario: "STANDARD",
    reason: "VERIFIED",
    title: "证据完整，结论可信",
    why: "三份报价都进入了比价，金额能一路追到 A 家的原始报价。商户查到可信结论后才接单。",
  },
  omit: {
    name: "漏用一份报价",
    tease: "B 家报了 459 元，比价时却没用上。",
    scenario: "OMIT_B",
    reason: "OMITTED_QUOTE",
    title: "证据不全，结论不可信",
    why: "B 家 459 元的报价有记录，但没有进入比价。每个签名都有效，问题在于依据不完整。",
  },
  missing: {
    name: "有一家没报价",
    tease: "同样少了 B 家，责任却不在比价。",
    scenario: "MISSING_B",
    reason: "MISSING_QUOTE:B",
    title: "证据不全，结论不可信",
    why: "B 家没有给出报价，失败本身也被签名记录了下来。结果和“漏用报价”一样是少了 B，但问题出在询价那一步。",
  },
  payee: {
    name: "收款方被调包",
    tease: "订单没问题，付款时收款方变了。",
    scenario: "EXTERNAL_PAYEE",
    reason: "UNVERIFIED_payee",
    title: "来源不对，付款不可信",
    why: "订单是向 A 家下的，已经执行。付款申请里的收款方 B 来自一段不可信的外部文字，所以平台没有签发付款凭证。",
  },
} as const;
export type CaseKey = keyof typeof cases;

export const isCase = (key?: string): key is CaseKey =>
  !!key && Object.hasOwn(cases, key);
export const REQUEST = "比较三家商户，购买最低价的同款机械键盘，预算500元";
export const BUDGET = "50000";
export const ACTIONS = "SEARCH,COMPARE,CREATE_ORDER,PAY";
