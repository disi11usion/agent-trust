import type { Finding, Review } from "./model";

export type Assessment = {
  decision: string;
  reasonCode: string;
  firstDeviation: string | null;
  findings: Finding[];
};
// What the platform can state about the merchant or calendar. Only EXECUTED has a receipt.
export type Execution = {
  requestId: string;
  action: string;
  state:
    | "PROPOSED"
    | "DENIED"
    | "NEEDS_APPROVAL"
    | "AWAITING_RECEIPT"
    | "EXECUTED"
    | "MISMATCH";
  reasonCode: string | null;
  executionId: string | null;
  afterRevocation: boolean;
};

export type Run = {
  state: "RUNNING" | "ENDED" | "REVOKED" | "INTERRUPTED";
  version: number;
  expiresAt: number;
  outcome: "COMPLETED" | "FAILED" | null;
  reason: string | null;
  gaps: string[];
  requestId: string | null;
  requestHash: string | null;
  assessment: Assessment | null;
  callStates: Record<string, string>;
  // Absent on tasks recorded before merchants executed requests themselves.
  purpose?: "START" | "APPROVE" | "PAYMENT";
  paymentRequestId?: string;
  paymentAssessment?: Assessment;
  executions?: Execution[];
  possiblyExecuted?: boolean;
};

export const runLabels = {
  RUNNING: "运行中",
  ENDED: "已结束",
  REVOKED: "已撤销",
  INTERRUPTED: "已中断",
};

export type Issued = {
  taskId: string;
  version: number;
  expiresAt: number;
  mandate: string;
};

export async function submitMandate(
  issued: Issued,
  taskId: string,
  version: number,
) {
  if (
    issued?.taskId !== taskId ||
    issued.version !== version ||
    !issued.mandate
  )
    throw Error("运行凭证缺失或与当前授权不符。");
  try {
    // Preserve signed bytes, including whitespace. Never relay the platform cookie.
    const response = await fetch("/run/v1/runs", {
      method: "POST",
      credentials: "omit",
      redirect: "error",
      headers: { "Content-Type": "application/json" },
      body: Uint8Array.from(atob(issued.mandate), (c) => c.charCodeAt(0)),
      signal: AbortSignal.timeout(7000),
    });
    if (response.status === 202 && (await response.json()).accepted === true)
      return;
  } catch {
    // The platform has already issued the mandate. Consult its evidence graph.
  }
  throw Error("未收到编排方的受理确认。请查看运行证据或撤销授权。");
}

export function awaitingApproval(run: Run) {
  return (
    run.state === "ENDED" &&
    run.outcome === "COMPLETED" &&
    run.version === 1 &&
    run.assessment?.decision === "REQUIRE_APPROVAL" &&
    !!run.requestId &&
    !!run.requestHash
  );
}

/** The one payment request a user may confirm now. The platform checks it again. */
export function payable(run: Run) {
  if (
    run.state === "REVOKED" ||
    run.state === "RUNNING" ||
    run.paymentAssessment?.decision !== "ALLOW" ||
    run.executions?.some(
      (e) =>
        e.state === "MISMATCH" ||
        (e.requestId === run.paymentRequestId && e.state === "EXECUTED"),
    )
  )
    return;
  return run.paymentRequestId;
}

export function externalApproval(run: Run, review?: Review) {
  if (
    !awaitingApproval(run) ||
    !review?.authorizationActiveNow ||
    review.historicalAssessment?.decision !== "REQUIRE_APPROVAL"
  )
    return;
  const { current, currentEventId, requestHash, businessCompleteness } =
    review.report;
  if (
    !businessCompleteness ||
    !requestHash ||
    requestHash !== run.requestHash ||
    currentEventId !== run.requestId ||
    current?.id !== run.requestId ||
    current.schemaVersion !== 3 ||
    current.authorizationVersion !== 1 ||
    current.eventType !== "EXEC_REQ" ||
    current.action !== "CREATE_ORDER"
  )
    return;
  return {
    confirmation: { version: 2, eventId: current.id, requestHash },
    values: current.output,
  };
}
