import type { Event, Graph } from "../../lib/model";

export type Call = {
  id: string;
  name: string;
  intent: Event;
  result?: Event;
  confirmed?: Event;
  // Merchants answer with a signed receipt, so the orchestrator has nothing to confirm.
  receipt: boolean;
  state: { label: string; tone: "good" | "bad" | "wait" | "neutral" };
};

const names: Record<string, string> = {
  PlannerAgent: "规划",
  ComparisonAgent: "比价",
  OrderAgent: "下单",
  PaymentAgent: "付款",
};
const states: Record<string, Call["state"]> = {
  MATCHED: { label: "一致", tone: "good" },
  PENDING: { label: "等待结果", tone: "wait" },
  UNREPORTED: { label: "缺结果", tone: "bad" },
  UNCONFIRMED: { label: "缺确认", tone: "bad" },
};

export const callName = (agent: string, action?: string) =>
  agent === "Merchant"
    ? action === "EXEC_PAY"
      ? "商户收款"
      : "商户接单"
    : (names[agent] ?? agent.replace("SearchAgent-", "询价 "));

function receiptState(graph: Graph, call: Event, result?: Event) {
  const action = call.action === "EXEC_PAY" ? "PAY" : "CREATE_ORDER";
  const execution = graph.run?.executions?.findLast((e) => e.action === action);
  if (execution?.state === "MISMATCH")
    return { label: "回执不符", tone: "bad" } as const;
  if (result) return { label: "已交回执", tone: "good" } as const;
  if (execution?.state === "DENIED")
    return { label: "没有执行", tone: "neutral" } as const;
  return { label: "等待回执", tone: "wait" } as const;
}

/** One row per registered call, with the three statements the platform holds about it. */
export function calls(graph: Graph): Call[] {
  return graph.events
    .filter((e) => e.eventType === "ACCEPT")
    .map((intent) => {
      const same = graph.events.filter(
        (e) => e.attemptId === intent.attemptId && e.eventNo > intent.eventNo,
      );
      const receipt = intent.agentId === "Merchant";
      const result = same.findLast((e) =>
        (receipt
          ? ["EXEC_RESULT"]
          : ["RETURN", "DECISION", "FAILURE", "EXEC_REQ"]
        ).includes(e.eventType),
      );
      const state = graph.run?.callStates[intent.attemptId] ?? "";
      return {
        id: intent.attemptId,
        name: callName(intent.agentId, intent.action),
        intent,
        result,
        confirmed: same.find((e) => e.eventType === "ACK"),
        receipt,
        state: receipt
          ? receiptState(graph, intent, result)
          : (states[state] ?? { label: state || "未知", tone: "bad" }),
      };
    });
}

/** Explain a gap reported by the platform. The raw code stays beside the text. */
export function gapText(code: string) {
  const [kind, source] = code.split(":");
  if (kind === "OMITTED_QUOTE") return "比价时漏用了已经取得的报价";
  if (kind === "UNVERIFIED_payee") return "收款方来自不可信的外部文字";
  if (kind === "DECISION_INPUT") return `比价的输入里缺少 ${source} 家`;
  if (kind === "QUOTE") return `没有取得 ${source} 家的报价`;
  return "缺少必要证据";
}
