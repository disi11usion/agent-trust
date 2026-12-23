import { useState } from "react";
import type { Event, Graph, Review } from "../../lib/model";
import { callName } from "./calls";
import { yuan } from "./story";

const signed = (minor: string, minus = false) =>
  `${minus ? "−" : "+"}${yuan(minor)}`;

/** Follow one field through the paths returned by the platform's own reconstruction. */
export function Lineage({ graph, review }: { graph: Graph; review: Review }) {
  const { current, parameterPaths } = review.report;
  const byId = new Map(graph.events.map((e) => [e.id, e]));
  const trail = (field: string) =>
    (parameterPaths[field] ?? []).flatMap((id) => byId.get(id) ?? []);
  const outside = trail("payee").find(
    (e) => e.sourceType === "EXTERNAL_UNTRUSTED",
  );
  const [field, setField] = useState(outside ? "payee" : "amountMinor");
  const [part, setPart] = useState(0);
  const path = trail(field);
  const quote = trail("amountMinor").find((e) => e.eventType === "INGEST");
  const { amountMinor, payee, merchantId } = current.output;
  const { priceMinor, shippingMinor, discountMinor } = quote?.output ?? {};
  const parts = [
    ["商品原价", yuan(priceMinor), `priceMinor = ${priceMinor}`],
    ["运费", signed(shippingMinor), `shippingMinor = ${shippingMinor}`],
    ["优惠", signed(discountMinor, true), `discountMinor = ${discountMinor}`],
  ];
  return (
    <section className="panel" aria-label="字段来源">
      <h2>这个字段从哪里来</h2>
      <div className="button-row" role="group" aria-label="字段">
        {[
          ["amountMinor", "金额 " + yuan(amountMinor)],
          ["payee", "收款方 " + payee],
        ].map(([name, text]) => (
          <button
            key={name}
            className="choice"
            aria-pressed={field === name}
            onClick={() => setField(name)}
          >
            {text}
          </button>
        ))}
      </div>
      {field === "payee" ? (
        <p>
          {outside
            ? `${payee} 直接来自一段外部文字，来源标记是 EXTERNAL_UNTRUSTED。它和订单上的 ${merchantId} 不一致。`
            : "收款方跟着报价一路传到申请，中途没有被替换。"}
        </p>
      ) : (
        quote && (
          <>
            <div className="sum">
              {parts.map(([name, value], i) => (
                <button
                  key={name}
                  aria-pressed={part === i}
                  onClick={() => setPart(i)}
                >
                  <span>{name}</span>
                  <b>{value}</b>
                </button>
              ))}
              <div>
                <span>合计</span>
                <b>{yuan(amountMinor)}</b>
              </div>
            </div>
            <p className="callout" aria-live="polite">
              <code>{parts[part][2]}</code>，来自证据 #{quote.eventNo}：
              {quote.output.merchantId} 家的原始报价。
            </p>
          </>
        )
      )}
      <h3>沿数据关系追到源头</h3>
      <ol className="trail">
        {path.map((e) => (
          <li key={e.id} className={e === outside ? "bad" : ""}>
            #{e.eventNo} {label(e)}
          </li>
        ))}
      </ol>
    </section>
  );
}

function label(e: Event) {
  if (e.sourceType === "EXTERNAL_UNTRUSTED") return "外部文字";
  if (e.eventType === "INGEST") return "原始报价";
  if (e.agentId === "Merchant") return "订单回执";
  if (e.agentId === "ComparisonAgent")
    return e.eventType === "DECISION" ? "比价决策" : "比价结果";
  return callName(e.agentId);
}
