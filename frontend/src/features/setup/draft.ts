export const PROCUREMENT = "procurement-v1";
export const SCHEDULING = "scheduling-v1";

export const defaultDraft = {
  count: "三",
  mode: "PURCHASE_PRODUCT",
  budget: "500",
  domain: PROCUREMENT,
  attendees: "ann,bob",
  duration: "30",
};

export type Draft = typeof defaultDraft;

export function requestText({
  domain,
  attendees,
  duration,
  count,
  mode,
  budget,
}: Draft) {
  if (domain === SCHEDULING)
    return "为" + attendees + "预约一个" + duration + "分钟会议";
  const intent =
    mode === "SEARCH_PRODUCT"
      ? "仅查询同款机械键盘价格"
      : mode === "UNRESOLVED"
        ? "同款机械键盘，合理就行"
        : "购买最低价的同款机械键盘，预算" + budget + "元";
  return "比较" + count + "家商户，" + intent;
}
