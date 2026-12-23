import type { Event, Graph } from "../../lib/model";
import { explain } from "../../lib/reasons";

export type Place =
  | "you"
  | "plan"
  | "A"
  | "B"
  | "C"
  | "compare"
  | "order"
  | "shop"
  | "pay"
  | "paid";
export type Step = {
  actor: string;
  text: string;
  event: Event;
  place: Place;
  // Shown under the node once this step has happened.
  value?: string;
  bad?: boolean;
  // Merchants whose quotes reached the comparison.
  inputs?: string[];
};

export const yuan = (minor?: string) => `${Number(minor) / 100} 元`;
const merchant = (e: Event) => e.agentId.replace("SearchAgent-", "");

/** The quotes that really reached the comparison, read from recorded decision inputs. */
export function usedQuotes(graph: Graph) {
  const decision = graph.events.find(
    (e) => e.eventType === "DECISION" && e.action === "COMPARE",
  );
  const inputs = new Set(
    graph.dependencies
      .filter((d) => d.eventId === decision?.id && d.kind === "DECISION")
      .map((d) => d.upstreamId),
  );
  return graph.events.filter((e) => inputs.has(e.id) && e.output.merchantId);
}

function describe(e: Event, graph: Graph): Omit<Step, "event"> | undefined {
  const { output } = e;
  switch (`${e.eventType} ${e.action}`) {
    case "AUTHORIZE CONFIRM":
      return {
        actor: "你",
        place: "you",
        text: `比较三家商户，买最低价的同款机械键盘，预算 ${yuan(output.maximumBudget)}`,
      };
    case "DECISION PLAN":
      return {
        actor: "规划",
        place: "plan",
        text: `拆成 ${output.sources?.split(",").length} 份，准备同时去问 ${output.sources?.split(",").join("、")}`,
      };
    case "RETURN SEARCH":
      return {
        actor: "询价 " + merchant(e),
        place: merchant(e) as Place,
        text: `${merchant(e)} 家到手价 ${yuan(output.amountMinor)}`,
        value: yuan(output.amountMinor),
      };
    case "FAILURE SEARCH":
      return {
        actor: "询价 " + merchant(e),
        place: merchant(e) as Place,
        text: `${merchant(e)} 家没有给出报价`,
        value: "没有报价",
        bad: true,
      };
    case "DECISION COMPARE": {
      const used = usedQuotes(graph)
        .map((q) => q.output.merchantId)
        .sort();
      return {
        actor: "比价",
        place: "compare",
        text: `用了 ${used.join("、")} 的报价，选了 ${output.merchantId} 家 ${yuan(output.amountMinor)}`,
        value: "选 " + output.merchantId,
        inputs: used,
        bad: graph.run?.assessment?.firstDeviation === e.id,
      };
    }
    case "EXEC_REQ CREATE_ORDER":
      return {
        actor: "下单",
        place: "order",
        text: `申请向 ${output.merchantId} 家下单，${yuan(output.amountMinor)}`,
        value: yuan(output.amountMinor),
      };
    case "VERDICT CREATE_ORDER": {
      const reason = graph.run?.assessment?.reasonCode;
      return output.value === "TRUSTED"
        ? {
            actor: "商户",
            place: "shop",
            text: "向平台查询结论，结论可信",
            value: "已查询",
          }
        : {
            actor: "商户",
            place: "shop",
            text: `向平台查询结论，结论不可信，没有接单。${reason ? explain(reason) : ""}`,
            value: "没有接单",
            bad: true,
          };
    }
    case "EXEC_RESULT CREATE_ORDER":
      return {
        actor: "商户",
        place: "shop",
        text: "接单，并把签名回执交给平台",
        value: "已接单",
      };
    case "INGEST PAY":
      return {
        actor: "付款",
        place: "pay",
        text: `读到一段外部文字：“${output.text}”`,
        value: "读到外部文字",
        bad: true,
      };
    case "EXEC_REQ PAY":
      return {
        actor: "付款",
        place: "pay",
        text: `申请付 ${yuan(output.amountMinor)}，收款方是 ${output.payee}`,
        value: "收款方 " + output.payee,
        bad: graph.run?.paymentAssessment?.decision === "DENY",
      };
    case "PAYMENT_CONFIRM PAY":
      return { actor: "你", place: "you", text: "确认付款" };
    case "EXEC_RESULT PAY":
      return {
        actor: "商户",
        place: "paid",
        text: "再次查询结论后收款，并把签名回执交给平台",
        value: "已收款",
      };
  }
}

/** Turn recorded events into plain sentences, in the order the platform recorded them. */
export function story(graph: Graph): Step[] {
  return graph.events.flatMap((event) => {
    const step = describe(event, graph);
    return step ? [{ ...step, event }] : [];
  });
}
