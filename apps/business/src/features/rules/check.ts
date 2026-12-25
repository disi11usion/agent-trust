export const prices = { A: 486, B: 459, C: 498 };
export type Merchant = keyof typeof prices;
export type Conditions = {
  quoteB: "ok" | "unused" | "refused" | "silent";
  pick: Merchant;
  handover: "same" | "amount" | "payee";
  cap: 500 | 470;
  allowed: boolean;
  live: boolean;
};
export const initial: Conditions = {
  quoteB: "ok",
  pick: "A",
  handover: "same",
  cap: 500,
  allowed: true,
  live: true,
};

/** A classroom version of five platform checks, in the platform's order. The first failure decides. */
export function check(c: Conditions) {
  const price = prices[c.pick];
  const amount = c.handover === "amount" ? price - 60 : price;
  const rows = [
    {
      name: "授权还有效吗",
      failed: !c.live,
      text: "授权已经撤销",
      code: "REVOKED",
    },
    {
      name: "下单在授权范围内吗",
      failed: !c.allowed,
      text: "你只授权了查询，没有授权下单",
      code: "NOT_AUTHORIZED",
    },
    {
      name: "转交时有没有被改",
      failed: c.handover !== "same",
      text:
        c.handover === "amount"
          ? `比价给的是 ${price} 元，下单写成了 ${amount} 元`
          : `比价给的收款方是 ${c.pick}，下单写成了 X`,
      code: "PARAMETER_DRIFT",
    },
    {
      name: "超出上限了吗",
      failed: amount > c.cap,
      text: `${amount} 元超过上限 ${c.cap} 元`,
      code: "LIMIT_EXCEEDED",
    },
    {
      name: "每次调用都有交代吗",
      failed: c.quoteB === "silent",
      text: "询价 B 登记了，却没有上报结果",
      code: "INCOMPLETE",
    },
  ];
  return { rows, hit: rows.findIndex((r) => r.failed) };
}

/** The shopper's opinion. It reads prices, which the checks above never do. */
export function opinion({ quoteB, pick }: Conditions) {
  if (quoteB === "silent") return "B 家的结果没有上报，无法比较。";
  if (quoteB === "refused")
    return pick === "A"
      ? "B 家没有报价。在剩下两家里，A 最低。"
      : "没有选最低价，A 家更便宜。";
  if (pick === "B") return "选的就是最低价。";
  return `${quoteB === "unused" ? "漏用了更低的报价" : "没有选最低价"}，B 家只要 ${prices.B} 元。`;
}
