import { Button } from "@heroui/react";
import type { View, Proposal } from "../../shared/src/model";
import { actionName, valueText } from "../../shared/src/words";
import type { Task } from "./useTask";

export const handoff = (v: View, id?: string) =>
  "/api/handoff?task=" + v.taskId + (id ? "&event=" + id : "");
export function Quotes({ v }: { v: View }) {
  const quotes = v.events
    .filter((e) => e.action === "SEARCH" && e.eventType === "RETURN")
    .sort((a, b) => a.content!.merchantId.localeCompare(b.content!.merchantId));
  const choice = v.events.findLast(
    (e) => e.action === "COMPARE" && e.eventType === "RETURN",
  );
  const queryOnly =
    v.declarations.at(-1)?.declaration.requestedGrant.actions.length === 0;
  if (!quotes.length) return null;
  return (
    <section>
      <h2>商户报价</h2>
      <table className="quotes">
        <thead>
          <tr>
            {["商户", "商品", "运费", "优惠", "到手价"].map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {quotes.map((e) => (
            <tr
              key={e.id}
              className={
                !queryOnly && choice?.selected === e.id ? "picked" : ""
              }
            >
              <td>
                {e.content?.merchantId} 家
                {!queryOnly && choice?.selected === e.id
                  ? "，已选"
                  : choice?.used?.includes(e.id)
                    ? "，已引用"
                    : v.unused.includes(e.id)
                      ? "，未引用"
                      : ""}
              </td>
              {[
                "priceMinor",
                "shippingMinor",
                "discountMinor",
                "amountMinor",
              ].map((k) => (
                <td key={k}>
                  {e.content?.[k] ? Number(e.content[k]) / 100 : "—"}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      <small>单位为元。报价来自签名上报。</small>
    </section>
  );
}
export function Payment({ v, p, task }: { v: View; p: Proposal; task: Task }) {
  const c = p.content;
  const cap = v.authorization?.grant.limits[p.action + ".amountMinor"]?.max;
  const pay = p.action === "PAY";
  return (
    <aside className="summary">
      <small>{pay ? "应付" : "订单金额"}</small>
      <h2>{valueText("amountMinor", c.amountMinor)}</h2>
      <p>收款方　{c.payee} 家</p>
      <p>
        商品　{c.productId === "KB-1" ? "同款机械键盘" : c.productId}，
        {c.quantity} 件
      </p>
      <p>授权上限　{cap ? valueText("amountMinor", String(cap)) : "未设置"}</p>
      <a target="_blank" rel="noopener" href={handoff(v, p.id)}>
        {pay ? "付款" : "下单"}前查看调用链
      </a>
      <Button
        isDisabled={task.busy || !!task.retry}
        onPress={() => void task.again(p)}
      >
        确认{actionName(p.action)}
      </Button>
      <small>金额、收款方或商品有任何变化，这次确认就作废。</small>
    </aside>
  );
}

/** Show reported calendar inputs and references without recomputing availability. */
export function Schedules({ v }: { v: View }) {
  const calendars = v.events.filter(
    (e) => e.action === "LOOKUP" && e.eventType === "RETURN",
  );
  const choice = v.events.findLast(
    (e) => e.action === "SCHEDULE" && e.eventType === "RETURN",
  );
  if (!calendars.length) return null;
  return (
    <section className="schedules">
      <h2>日程查询结果</h2>
      {calendars.map((e) => (
        <p key={e.id}>
          {e.content?.attendee} ·{" "}
          {e.content?.busy
            ? "忙碌时段 " + valueText("busy", e.content.busy)
            : "未报告忙碌时段"}
          {choice?.used?.includes(e.id)
            ? " · 已引用"
            : v.unused.includes(e.id)
              ? " · 未引用"
              : ""}
        </p>
      ))}
      {choice && (
        <p>
          排期选择 · {valueText("start", choice.content?.start)} –{" "}
          {valueText("end", choice.content?.end)}
        </p>
      )}
    </section>
  );
}
