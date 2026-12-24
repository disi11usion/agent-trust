import type { DriftAnalysis } from "./drift";
import type {
  Application,
  GrantHistory,
  AuthorityContext,
} from "./authorization";
import type { FieldGraph } from "./fieldGraph";
export type Data = Record<string, string>;
export type Action = {
  kind: string;
  output: Record<
    string,
    { type: string; marked: boolean; origin: string; from?: string[] }
  >;
  accepts?: { action: string; many?: boolean; outcome?: string }[] | null;
  timeoutMs?: number;
  retry?: number;
};
export type Agent = {
  agentId: string;
  digest: string;
  displayName?: string;
  description?: string;
  softwareVersion?: string;
  expiresAt: number;
  reporter: string;
  actions: Record<string, Action>;
};
export type Provenance =
  | { kind: "UNRESOLVED"; agentId?: null; eventId?: null; field?: null }
  | {
      kind:
        | "CALLER_SUPPLIED"
        | "SIGNED_FAILURE"
        | "SIGNED_WITNESS"
        | "AGENT_COMPUTED"
        | "AGENT_GENERATED"
        | "EXTERNAL_UNTRUSTED";
      agentId: string;
      eventId: string;
      field: string;
    };
export type Lineage = {
  origin: string;
  sensitive: boolean;
  provenance: Provenance;
  expectedProvenance?: Provenance | null;
  transfer?: "MATCHED" | "DRIFT" | "MISSING" | null;
  field: string;
  state: string;
  sources: Record<string, string | null>;
  // Null when the field is declared sensitive.
  actual: string | null;
};
export type Evidence = {
  id: string;
  eventNo: number;
  eventType: string;
  agentId: string;
  action: string;
  attemptId: string;
  authorizationVersion?: number | null;
  at: number;
  messageSigner: string | null;
  declarationDigest?: string;
  actionKind?: string;
  effectiveAuthorizationVersion?: number;
  parentEventId?: string | null;
  afterRevocation?: boolean;
  authorization?: {
    grant: Grant;
    expiresAt: number;
    authorizationId: string;
    catalogDigest: string;
    declarationDigest: string;
  };
  mandate?: {
    mandateId: string;
    expiresAt: number;
    confirmedRequestEventId: string | null;
    requestHash: string | null;
  };
  ticket?: {
    mandateEventId: string;
    mandateId: string;
    issuedAt: number;
    expiresAt: number;
  };
  application?: Application;
  executedAt?: number;
  latestVerdictEventId?: string | null;
  executionBinding?: {
    verdictEventId: string;
    requestEventId: string;
    conclusionDigest: string;
  };
  conclusion?: {
    requestEventId: string;
    conclusionId: string;
    nonce: string;
    conclusionDigest: string;
    issuedAt: number;
    expiresAt: number;
  };
  eventHash: string;
  sourceType: string;
  content?: Data;
  output: Data;
  used?: string[];
  provided?: string[];
  selected?: string;
  callee?: string;
  state?: string;
  originalRequest?: string;
  differences?: {
    field: string;
    expected: string | null;
    actual: string | null;
  }[];
  lineage?: Lineage[];
};
export type Proposal = {
  action: string;
  content: Data;
  executed: boolean;
  canConfirm: boolean;
  id: string;
  requestHash: string;
  assessmentSource: "SIGNED_QUERY" | "CURRENT_EVALUATION";
  assessment: { value: string; reasonCode: string };
};
export type Grant = {
  actions: string[];
  maxExecutions: Record<string, number>;
  reconfirm: string[];
  limits: Record<string, Record<string, unknown>>;
};
export type RelationKind =
  | "REQUEST_CONTEXT"
  | "AUTHORIZATION"
  | "RUN"
  | "CONFIRMS"
  | "INVOCATION"
  | "RETRY_OF"
  | "PROVIDED"
  | "UNUSED"
  | "DATA"
  | "DECISION"
  | "SELECTED"
  | "EXECUTION_BASIS"
  | "EXECUTION"
  | "QUERY"
  | "ACKNOWLEDGEMENT"
  | "CONFLICT";
export type BackwardTrace = {
  focusEventId: string;
  focusEventType: string;
  ancestorEventIds: string[];
  supportingEventIds: string[];
  sideBranchEventIds: string[];
  relations: { source: string; target: string; kind: RelationKind }[];
  gaps: { eventId: string; reason: string }[];
};
export type EventReport = View & {
  driftAnalysis: DriftAnalysis;
  currentEventId: string;
  backwardTrace: BackwardTrace;
  authorizationContext: AuthorityContext;
};
export type View = {
  fieldGraph: FieldGraph;
  authorizationHistory: GrantHistory[];
  taskId: string;
  originalRequest: string;
  entryAgent: string;
  version: number;
  state: string;
  revoked: boolean;
  authorization?: { grant: Grant; expiresAt: number };
  integrity: { trusted: boolean; historyHash: string };
  events: Evidence[];
  proposals: Proposal[];
  unused: string[];
  missingAgents: string[];
  extraAgents: string[];
  gaps: string[];
  edges: { source: string; target: string; kind: string }[];
  declarations: {
    eventId: string;
    userRequestEventId: string;
    authorizationEventId: string | null;
    supersededByEventId: string | null;
    declaration: {
      version: number;
      supersedes: string | null;
      goal: string;
      plan: string[];
      facts: Data;
      keyFields: string[];
      requestedGrant: Grant;
      reason?: string;
    };
    expands: boolean;
    digest: string;
  }[];
};
export type Permit = { taskId: string; mandate: string };
export async function api<T>(path: string, body?: unknown): Promise<T> {
  const response = await fetch(
    "/api/" + path,
    body === undefined
      ? {}
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        },
  );
  if (!response.ok)
    throw Error(
      (
        {
          503: "证据链平台暂不可用，请稍后重试。",
          409: "声明或申请已变化，请刷新后核对。",
          422: "证据复验失败，请勿执行。",
          403: "身份未登记或凭证已失效。",
          404: path.includes("trace-report?")
            ? "找不到该字段，请检查事件和字段名。"
            : path.startsWith("events/")
              ? "找不到事件，请检查事件编号和所有者会话。"
              : "找不到任务，请检查浏览器会话。",
        } as Record<number, string>
      )[response.status] ?? "请求未完成，请检查服务。",
    );
  const raw = await response.text();
  return JSON.parse(raw || "null");
}
export async function deliver(p: Permit) {
  const response = await fetch("/api/runs", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: Uint8Array.from(atob(p.mandate), (c) => c.charCodeAt(0)),
  });
  if (!response.ok)
    throw Error(
      response.status === 422
        ? "入口不支持这条原文。可参考示例修改后重新提交。"
        : "凭证转交失败，请核对任务记录。",
    );
}
export function unbounded(g: Grant, agents: Agent[]) {
  return [
    ...new Set(
      agents.flatMap((a) =>
        g.actions.flatMap((k) =>
          Object.entries(a.actions[k]?.output ?? {})
            .filter(
              ([f, v]) =>
                v.type === "integer" &&
                !["equals", "in", "max"].some(
                  (op) => op in (g.limits[k + "." + f] ?? {}),
                ),
            )
            .map(([f]) => k + "." + f),
        ),
      ),
    ),
  ];
}
