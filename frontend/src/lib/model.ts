import type { Run } from "./run";

export type Task = {
  id: string;
  originalRequest: string;
  status: string;
  domainId?: string;
  paid?: boolean;
  external?: boolean;
  // Derived in the browser from a loaded evidence graph.
  tone?: string;
};
export type Proposal = {
  version: number;
  intent: { type: string; limits?: Record<string, string> };
  actions: string[];
};
export type Event = {
  id: string;
  eventNo: number;
  schemaVersion: number;
  authorizationId: string | null;
  parentEventId: string | null;
  agentId: string;
  eventType: string;
  action: string;
  status: string;
  occurredAt: string;
  authorizationVersion: number | null;
  delegationId: string | null;
  attemptId: string;
  eventHash: string;
  historyHash: string;
  keyId: string;
  signature: string;
  sourceType: string;
  input: Record<string, string>;
  output: Record<string, string>;
};
export type Edge = { eventId: string; upstreamId: string; kind: string };
export type Graph = {
  run?: Run;
  integrity?: { trusted: boolean; unverifiedSegments: string[] };
  proposal?: Proposal | null;
  events: Event[];
  dependencies: Edge[];
  decisions: { eventId: string; decision: string; reasonCode: string }[];
};
type Lineage = {
  eventId: string;
  field: string;
  value: string;
  transformation: string;
  verification: string;
  sources: {
    eventId: string;
    field: string;
    value: string;
    sourceType: string;
  }[];
};
export type Finding = {
  code: string;
  eventId: string | null;
  expected: string | null;
  actual: string | null;
  agentId: string | null;
  affectedFields: string[];
  evidenceIds: string[];
};
export type RiskSignal = {
  code: string;
  level: "EXPOSURE" | "DEPENDENCY" | "VIOLATION";
  sourceEventId: string;
  decisionEventId: string;
  affectedRequestId: string;
  agentId: string;
  propagationPath: string[];
  affectedFields: string[];
};
export type Review = {
  rules: {
    recorded: string | null;
    current: string;
    status: "MATCH" | "CHANGED" | "UNRECORDED" | "UNVERIFIED";
  };
  decisionDetailsStatus:
    "ABSENT" | "UNSIGNED" | "VERIFIED" | "MISMATCH" | "UNVERIFIED";
  recordedFindings: Finding[];
  execution: {
    status: string;
    fullHistoryVerified: boolean;
    verdictId: string | null;
    resultId: string | null;
    resource: string | null;
    gaps: string[];
    findings: Finding[];
  };
  report: {
    taskId: string;
    root: Event;
    authorization: Event | null;
    participants: string[];
    parameterPaths: Record<string, string[]>;
    currentEventId: string;
    requestHash: string | null;
    anomalies: Finding[];
    riskSignals: RiskSignal[];
    current: Event;
    reconstructionStatus: string;
    causalNodes: string[];
    sideBranches: string[];
    fullGraph: Edge[];
    executionTimeline: Event[];
    missingEvidence: string[];
    parameterLineage: Lineage[];
    businessCompleteness: boolean;
    evidenceSnapshot: string;
    integrity: {
      signatureValid: boolean;
      hashDagValid: boolean;
      structuralIntegrity: boolean;
      historyValid: boolean;
      unverifiedSegments: string[];
    };
  };
  historicalAssessment: {
    decision: string;
    reasonCode: string;
    firstDeviation: string | null;
    findings: Finding[];
  } | null;
  recordedDecision: { decision: string; reasonCode: string } | null;
  authorizationActiveNow: boolean;
  recordedDecisionStatus: string;
};
export function isTraceTarget(event: Event) {
  return event.eventType === "EXEC_REQ" || event.eventType === "FAILURE";
}

export function matchesReview(review: Review, taskId: string, eventId: string) {
  // A response can arrive after the user has switched tasks or selected a different request.
  const { report } = review;
  return (
    report.taskId === taskId &&
    report.currentEventId === eventId &&
    report.current?.id === eventId
  );
}

export function approvalCandidate(review?: Review) {
  if (
    review?.rules.status !== "MATCH" ||
    review.decisionDetailsStatus !== "VERIFIED" ||
    review.recordedDecisionStatus !== "VERIFIED" ||
    review.execution.status !== "WAITING_APPROVAL" ||
    review.report.current.schemaVersion !== 2 ||
    review.recordedDecision?.decision !== "REQUIRE_APPROVAL" ||
    review.historicalAssessment?.decision !== "REQUIRE_APPROVAL" ||
    !review.authorizationActiveNow
  )
    return;
  const { current, requestHash } = review.report;
  if (
    !requestHash ||
    current.action !== "CREATE_ORDER" ||
    current.authorizationVersion !== 1
  )
    return;
  return {
    confirmation: {
      version: current.authorizationVersion + 1,
      eventId: current.id,
      requestHash,
    },
    values: current.output,
  };
}
