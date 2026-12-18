export type Task = {
  id: string;
  originalRequest: string;
  status: string;
  domainId?: string;
  paid?: boolean;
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
type Finding = {
  code: string;
  eventId: string | null;
  expected: string | null;
  actual: string | null;
  agentId: string | null;
  affectedFields: string[];
  evidenceIds: string[];
};
export type Review = {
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
export const views = [
  "完整执行",
  "因果子图",
  "调用",
  "授权",
  "数据",
  "决策",
  "旁支与重试",
  "参数血缘",
];
const relations: Record<string, string> = {
  调用: "INVOCATION",
  授权: "AUTHORIZATION",
  数据: "DATA",
  决策: "DECISION",
};

export function project(
  graph: Graph,
  review: Review | undefined,
  view: string,
) {
  const report = review?.report;
  if (!report) return graph;
  const ids = new Set(report.causalNodes);
  let events = report.executionTimeline;
  let dependencies = report.fullGraph;
  if (view === "因果子图") events = events.filter((e) => ids.has(e.id));
  if (view === "旁支与重试")
    events = events.filter(
      (e) =>
        !ids.has(e.id) || ["RETRY", "FAILURE", "REPLAN"].includes(e.eventType),
    );
  if (view === "参数血缘") {
    const pairs = new Set(
      report.parameterLineage.flatMap((hop) =>
        hop.sources.map((source) => source.eventId + ":" + hop.eventId),
      ),
    );
    dependencies = dependencies.filter(
      (edge) =>
        (edge.kind === "DATA" || edge.kind === "DECISION") &&
        pairs.has(edge.upstreamId + ":" + edge.eventId),
    );
  }
  if (relations[view])
    dependencies = dependencies.filter((d) => d.kind === relations[view]);
  if (relations[view] || view === "参数血缘") {
    const endpoints = new Set(
      dependencies.flatMap((d) => [d.eventId, d.upstreamId]),
    );
    if (view === "参数血缘") {
      for (const hop of report.parameterLineage) {
        endpoints.add(hop.eventId);
        for (const origin of hop.sources) endpoints.add(origin.eventId);
      }
    }
    events = events.filter((e) => endpoints.has(e.id));
  }
  const visible = new Set(events.map((e) => e.id));
  return {
    events,
    dependencies: dependencies.filter(
      (d) => visible.has(d.eventId) && visible.has(d.upstreamId),
    ),
    decisions: [],
  };
}

export function layout(graph: Graph, expanded: boolean, compact = false) {
  const groups = new Map<string, Event[]>();
  const owner = new Map<string, string>();
  for (const e of graph.events) {
    const key =
      expanded || e.eventType === "REPLAN" ? e.id : (e.delegationId ?? e.id);
    groups.set(key, [...(groups.get(key) ?? []), e]);
    owner.set(e.id, key);
  }
  const links = new Map<
    string,
    { source: string; target: string; kind: string; kinds: string[] }
  >();
  for (const edge of graph.dependencies) {
    const source = owner.get(edge.upstreamId),
      target = owner.get(edge.eventId);
    if (!source || !target || source === target) continue;
    const key = source + ":" + target;
    const link = links.get(key);
    if (!link)
      links.set(key, { source, target, kind: edge.kind, kinds: [edge.kind] });
    else if (!link.kinds.includes(edge.kind)) {
      link.kinds.push(edge.kind);
      // One connector per pair in the overview. Keep all relations for inspection.
      if (link.kind === "INVOCATION" || edge.kind === "DATA")
        link.kind = edge.kind;
    }
  }
  const incoming = new Map<string, string[]>();
  for (const link of links.values()) {
    if (!incoming.has(link.target)) incoming.set(link.target, []);
    incoming.get(link.target)!.push(link.source);
  }
  const ranks = new Map<string, number>();
  const rows: string[][] = [];
  for (const key of groups.keys()) {
    const parents = incoming.get(key) ?? [];
    let rank = Math.max(0, ...parents.map((l) => (ranks.get(l) ?? -1) + 1));
    while (rows[rank]?.length >= 4) rank++;
    ranks.set(key, rank);
    (rows[rank] ??= []).push(key);
  }
  // Leave separate lanes for direct fan-out and long edges around a rank.
  const rankGap = compact ? 86 : 112;
  return {
    rankGap,
    nodes: [...groups].map(([id, events]) => {
      const rank = ranks.get(id)!,
        row = rows[rank];
      return {
        id,
        events,
        x: (row.indexOf(id) - (row.length - 1) / 2) * (compact ? 118 : 239),
        y: rank * rankGap,
      };
    }),
    links: [...links.values()],
  };
}

export function isTraceTarget(event: Event) {
  return event.eventType === "EXEC_REQ" || event.eventType === "FAILURE";
}

export function matchesReview(review: Review, taskId: string, eventId: string) {
  const { report } = review;
  return (
    report.taskId === taskId &&
    report.currentEventId === eventId &&
    report.current?.id === eventId
  );
}

export function approvalCandidate(review?: Review) {
  if (
    review?.recordedDecisionStatus !== "VERIFIED" ||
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
