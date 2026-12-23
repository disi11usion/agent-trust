import type { Event, Graph } from "./model";
import type { Assessment, Execution, Run } from "./run";
import { explain } from "./reasons";

export type Outcome = {
  tone: "good" | "bad" | "wait" | "neutral";
  // A short status for the task history.
  label: string;
  title: string;
  detail: string;
  // Raw codes from the platform. Never replaced by the translated text.
  codes: string[];
  deviation?: string;
};

const yuan = (minor: string) => (Number(minor) / 100).toFixed(2);

function purchase(request?: Event) {
  if (!request?.output.amountMinor) return "";
  const { merchantId, amountMinor } = request.output;
  return `商户 ${merchantId}，${yuan(amountMinor)} 元。`;
}

function rejected(assessment: Assessment, request?: Event, grant?: Event) {
  const { reasonCode, findings, firstDeviation } = assessment;
  const limit = grant?.output.maximumBudget;
  const amount = request?.output.amountMinor;
  const payee = findings.find((f) => f.code === "PAYEE_CHANGED");
  const detail =
    reasonCode === "INVALID_DELEGATION" &&
    limit &&
    amount &&
    Number(amount) > Number(limit)
      ? `最低总价 ${yuan(amount)} 元，超过 ${yuan(limit)} 元的预算。`
      : payee
        ? `订单的商户是 ${payee.expected}，付款申请的收款方却是 ${payee.actual}。${explain(reasonCode)}`
        : explain(reasonCode);
  return {
    detail,
    codes: [`${request?.action ?? "EXEC_REQ"} → DENY`, reasonCode],
    deviation: firstDeviation ?? undefined,
  };
}

/** Summarize only facts returned by the platform. An orchestrator statement never counts as success. */
export function outcome(graph?: Graph): Outcome | undefined {
  if (!graph) return;
  // An untrusted chain invalidates every other statement, even when no run can be derived.
  if (graph.integrity && !graph.integrity.trusted)
    return {
      tone: "bad",
      label: "证据不可信",
      title: "证据不可信",
      detail: "证据链没有通过核验。下面的记录只能用来排查，不能当作结论。",
      codes: graph.integrity.unverifiedSegments,
    };
  const run = graph.run;
  if (!run) return;
  const byId = new Map(graph.events.map((e) => [e.id, e]));
  const current = (run.executions ?? []).filter(
    (e) => byId.get(e.requestId)?.authorizationVersion === run.version,
  );
  const find = (action: string) => current.find((e) => e.action === action);
  const conflict = run.executions?.find((e) => e.state === "MISMATCH");
  if (conflict)
    return {
      tone: "bad",
      label: "回执不符",
      title: "执行回执与申请不符",
      detail: "执行方上报的内容与平台核验过的申请不一致，需要人工核对。",
      codes: [conflict.action, "EXECUTION_MISMATCH"],
    };
  return (
    executed(run, find, byId) ??
    uncertain(run) ??
    active(run, find("CREATE_ORDER")?.state === "EXECUTED") ??
    assessed(run, find, graph, byId)
  );
}

type Find = (action: string) => Execution | undefined;
type Events = ReadonlyMap<string, Event>;

function executed(run: Run, find: Find, byId: Events): Outcome | undefined {
  const done = [find("PAY"), find("BOOK_MEETING")].find(
    (e) => e?.state === "EXECUTED",
  );
  if (!done) return;
  const request = byId.get(done.requestId);
  const paid = done.action === "PAY";
  const { attendees, start, end } = request?.output ?? {};
  return {
    tone: "good",
    label: paid ? "已付款" : "已预订",
    title: paid ? "已下单并付款" : "会议已预订",
    detail:
      (paid
        ? purchase(request)
        : `${attendees?.replaceAll(",", "、")}，${start}～${end}。`) +
      (done.afterRevocation || run.state === "REVOKED"
        ? "可信结论在撤销前签发，平台已核验执行回执。"
        : `平台已核验${paid ? "商户" : "日历"}的执行回执。`),
    codes: [`${done.action} → EXECUTED`],
  };
}

function uncertain(run: Run): Outcome | undefined {
  // No receipt is not proof that nothing happened.
  if (!run.possiblyExecuted || run.state === "RUNNING") return;
  return {
    tone: "wait",
    label: "等待回执",
    title: "可能已执行，等待回执",
    detail: `平台已签发可信结论，但还没有收到执行回执。${run.state === "REVOKED" ? "撤销前签发的结论仍可能被执行。" : ""}不能据此认为没有执行。`,
    codes: ["AWAITING_RECEIPT"],
  };
}

function active(run: Run, ordered: boolean): Outcome | undefined {
  const kept = ordered ? "订单已经创建，会继续保留。" : "";
  if (run.state === "RUNNING")
    return {
      tone: "neutral",
      label: "运行中",
      title: run.purpose === "PAYMENT" ? "商户正在处理付款" : "智能体正在运行",
      detail: "每次调用登记后，证据会陆续显示在下面。",
      codes: [],
    };
  if (run.state === "REVOKED")
    return {
      tone: "neutral",
      label: "已撤销",
      title: ordered ? "已下单，授权随后撤销" : "授权已撤销",
      detail: kept + "平台不会再签发可信结论，执行方会拒绝新的请求。",
      codes: ["REVOKED"],
    };
  if (run.state === "INTERRUPTED")
    return {
      tone: "bad",
      label: "已中断",
      title: ordered ? "已下单，后续运行中断" : "运行中断",
      detail: `${kept}运行凭证到期时仍没有结束声明。已有的证据仍可核验。`,
      codes: ["RUN_END"],
    };
}

function assessed(
  run: Run,
  find: Find,
  graph: Graph,
  byId: Events,
): Outcome | undefined {
  const grant = graph.events.findLast((e) => e.eventType === "AUTHORIZE");
  const payment = run.paymentAssessment;
  const payRequest = byId.get(run.paymentRequestId ?? "");
  const request = byId.get(run.requestId ?? "");
  const order = find("CREATE_ORDER");
  const ordered = order?.state === "EXECUTED";
  if (payment?.decision === "DENY")
    return {
      tone: "bad",
      label: "付款已拦截",
      title: ordered ? "已下单，付款申请未通过" : "付款申请未通过",
      ...rejected(payment, payRequest, grant),
    };
  if (ordered)
    return {
      tone: payment ? "wait" : "neutral",
      label: payment ? "待付款" : "已下单",
      title: payment ? "已下单，等你确认付款" : "已下单，没有付款申请",
      detail:
        purchase(byId.get(order.requestId)) + "平台已核验商户的订单回执。",
      codes: ["CREATE_ORDER → EXECUTED"],
    };
  const verdict = run.assessment;
  if (verdict?.decision === "REQUIRE_APPROVAL")
    return {
      tone: "wait",
      label: "待确认",
      title: "还没有下单，等你确认报价",
      detail: purchase(request) + explain(verdict.reasonCode),
      codes: [`${request?.action} → REQUIRE_APPROVAL`, verdict.reasonCode],
    };
  if (verdict?.decision === "DENY")
    return {
      tone: "bad",
      label: "已拦截",
      title:
        request?.action === "BOOK_MEETING"
          ? "已拦截，没有预订"
          : "已拦截，没有下单",
      ...rejected(verdict, request, grant),
    };
  if (verdict)
    return {
      tone: "wait",
      label: "未执行",
      title: "申请通过核验，但没有执行",
      detail: run.executions
        ? "执行方没有完成这次请求，请查看证据缺口。"
        : "这是旧版本的任务，当时平台只核验申请，没有接入执行方。",
      codes: [`${request?.action} → ALLOW`, ...run.gaps],
    };
  const compared = graph.events.findLast(
    (e) => e.eventType === "RETURN" && e.action === "COMPARE",
  );
  if (run.outcome === "COMPLETED" && compared && !run.gaps.length)
    return {
      tone: "good",
      label: "已比价",
      title: "比价完成，没有下单",
      detail: purchase(compared) + "本次授权只包含查询和比价。",
      codes: ["COMPARE"],
    };
  const reason = run.reason || run.gaps[0];
  return {
    tone: "bad",
    label: "未完成",
    title: "运行没有完成，未提出申请",
    detail: reason ? explain(reason) : "没有找到可以核验的申请。",
    codes: run.gaps.length ? run.gaps : reason ? [reason] : [],
  };
}
