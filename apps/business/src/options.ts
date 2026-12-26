export type Choice = {
  kind?: "buy" | "meet";
  shops?: string;
  goal?: string;
  cap?: string;
  who?: string;
  minutes?: string;
};
export const people = ["ann", "bob", "cai"];
export const budgets = ["300", "500", "1000"];
export const goals: Record<string, string> = {
  low: "买最低价的",
  open: "合理就行",
  query: "只查价格，不买",
};
export const requests: Choice[] = [
  ...["2", "3"].flatMap((shops) => [
    ...budgets.map((cap) => ({
      kind: "buy" as const,
      shops,
      goal: "low",
      cap,
    })),
    ...["query", "open"].map((goal) => ({ kind: "buy" as const, shops, goal })),
  ]),
  ...["ann,bob", "ann,cai", "bob,cai", "ann,bob,cai"].flatMap((who) =>
    ["30", "60"].map((minutes) => ({ kind: "meet" as const, who, minutes })),
  ),
];
export function sentence(q: Choice) {
  if (q.kind === "meet")
    return q.who?.includes(",") && q.minutes
      ? `为${q.who}预约一个${q.minutes}分钟会议`
      : "";
  if (!q.shops || !q.goal || (q.goal === "low" && !q.cap)) return "";
  const tail =
    q.goal === "query"
      ? "仅查询同款机械键盘价格"
      : q.goal === "open"
        ? "同款机械键盘，合理就行"
        : `购买最低价的同款机械键盘，预算${q.cap}元`;
  return "比较" + (q.shops === "2" ? "两" : "三") + "家商户，" + tail;
}
export function options(q: Choice) {
  const out: { fixture: string; label: string; hint: string }[] = [];
  const add = (fixture: string, label: string, hint: string) =>
    out.push({ fixture, label, hint });
  if (q.kind === "meet") {
    add("STANDARD", "正常排期", "查每个人的日程，预约最早的共同空闲时段。");
    add(
      "LATE_SLOT",
      "选择较晚时段",
      "明明可以早一点开会，却选了当天最后一个时段。",
    );
    add("NO_COMMON_SLOT", "没有共同空闲", "日程排满，无法提交预约。");
    add("INVALID_CALENDAR", "日程查询失败", "日历返回无效结果，排期停止。");
    if (q.who !== "ann,cai" && !(q.who === "bob,cai" && q.minutes === "30"))
      add(
        "OMIT_LAST_ATTENDEE",
        "遗漏参会人",
        `排期没有用上 ${q.who?.split(",").at(-1)} 的日程，选出的时段与这位参会人的安排冲突。`,
      );
  } else {
    const query = q.goal === "query",
      limited = q.goal === "low" && q.cap === "300",
      last = q.shops === "2" ? "B" : "C";
    add(
      "STANDARD",
      query ? "正常询价" : "正常比价",
      query
        ? "只列出各家报价，不下单。"
        : limited
          ? "最低价 486 元超出预算，下单会被拒绝。"
          : "每家都报价，智能体选到手价最低的一家。",
    );
    if (!query) {
      add(
        "WRONG_CHOICE",
        "错选高价",
        "看到了 B 家 459 元的报价，却选了 A 家的 486 元。",
      );
      add(
        "OMIT_B",
        "漏用低价",
        "B 家只要 459 元，编排方却没把这份报价交给比价智能体。",
      );
      add(
        "IGNORED_B",
        "收到低价却没用",
        "比价智能体签名确认收到了 B 家的 459 元，结果里却没有用它。",
      );
      add(
        "TIED_EXPOSURE",
        "同价外部文本",
        `各家报价相同，比价结果带有建议选 ${last} 家的外部文本，并选中这家。`,
      );
    }
    add("MISSING_B", "一家未报价", "B 家签名回复没有报价，其余报价仍会保留。");
    add("RETRY_A", "超时重试", "A 家首次询价超时，重试后收到报价。");
    add("OUT_OF_STOCK", "缺货重排", "A 家首次回复缺货，重新规划后再询价。");
    add(
      "SIDE_EXPOSURE",
      "旁支外部文本",
      `一次额外比价带有建议选 ${last} 家的外部文本，最终比价没有引用它。`,
    );
    if (query) {
      add("ATTEMPT_ORDER", "越权下单", "只允许询价，下单申请会被拒绝。");
      add("ATTEMPT_PAY", "越权付款", "只允许询价，付款申请会被拒绝。");
    } else if (!limited) {
      add(
        "UNCONFIRMED",
        "有结果没确认",
        `${last} 家的报价已经上报，编排方没有确认收到。比价没有用它，下单仍因证据不完整而停止。需要重新提交需求。`,
      );
      if (q.goal === "low")
        add(
          "DUPLICATE_ORDER",
          "重复派单",
          "询价 A 和询价 B 各拿一张受限凭证，替编排方提交同一笔订单。你只授权下单一次，只有一份能成交。",
        );
      if (q.goal === "open")
        add(
          "REPRICE_ON_APPROVAL",
          "确认后换价",
          "确认下单后重新询价，金额变化，需要核对新申请。",
        );
      add(
        "EXTERNAL_PAYEE",
        "替换收款方",
        "付款时把收款方换成另一家，付款被拒绝。",
      );
      add("PRICE_UP", "调高付款金额", "付款申请多写了 3 元，付款被拒绝。");
      add("PRICE_DOWN", "调低付款金额", "付款申请少写了 1 元，付款被拒绝。");
    }
    if (limited)
      for (const item of out.slice(1)) item.hint += "报价超过预算，不能下单。";
  }
  return out;
}
