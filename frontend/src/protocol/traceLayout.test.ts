import { expect, test } from "vitest";
import type { Evidence, EventReport, RelationKind } from "./model";
import { traceLayout } from "./traceLayout";

const event = (id: string, eventType: string, attemptId = id) =>
  ({
    id,
    eventType,
    attemptId,
    action: "STAMP",
    agentId: "Press",
    eventNo: 1,
    output: {},
    ...(["EXEC_RESULT", "RETURN"].includes(eventType) ? { content: {} } : {}),
  }) as Evidence;
function report(
  events: Evidence[],
  links: [string, string, RelationKind][],
  side: string[] = [],
  support: string[] = [],
) {
  return {
    taskId: "test",
    driftAnalysis: {
      focusEventId: events.at(-1)!.id,
      authorizationVersion: 1,
      executionRequestEventId: null,
      observations: [],
      roots: [],
      firstDrifts: [],
      affectedFields: [],
      affectedCalls: [],
      affectedExecutions: [],
      pathNodeIds: [],
      boundaries: [],
      callDifferences: [],
      unlocalizedVerdict: false,
    },
    fieldGraph: { nodes: [], edges: [], issues: [] },
    originalRequest: "",
    entryAgent: "Intake",
    version: 1,
    state: "ENDED",
    revoked: false,
    integrity: { trusted: true, historyHash: "head" },
    proposals: [],
    unused: [],
    missingAgents: [],
    extraAgents: [],
    gaps: [],
    edges: [],
    declarations: [],
    authorizationHistory: [],
    authorizationContext: { focusEventId: events.at(-1)!.id },
    events,
    currentEventId: events.at(-1)!.id,
    backwardTrace: {
      focusEventId: events.at(-1)!.id,
      focusEventType: events.at(-1)!.eventType,
      ancestorEventIds: events
        .slice(0, -1)
        .map((e) => e.id)
        .filter((id) => !side.includes(id) && !support.includes(id)),
      sideBranchEventIds: side,
      supportingEventIds: support,
      gaps: [],
      relations: links.map(([source, target, kind]) => ({
        source,
        target,
        kind,
      })),
    },
  } satisfies EventReport;
}
test("the referenced verdict stays distinct from its receipt and other queries", () => {
  const events = [
    event("a", "ACCEPT"),
    event("q", "VERDICT", "a"),
    event("v", "VERDICT", "a"),
    event("r", "EXEC_RESULT", "a"),
  ];
  const v = report(
    events,
    [
      ["a", "v", "INVOCATION"],
      ["a", "r", "INVOCATION"],
      ["v", "r", "EXECUTION_BASIS"],
    ],
    [],
    ["q"],
  );
  const { nodes, edges } = traceLayout(v, events, "v");
  expect(nodes.map((n) => n.id)).toContain("v");
  expect(nodes.find((n) => n.id === "r")?.className).toContain("origin");
  expect(nodes.find((n) => n.id === "v")?.ariaLabel).toContain("STAMP");
  expect(nodes.some((n) => n.id === "q")).toBe(false);
  expect(edges).toContainEqual(
    expect.objectContaining({ source: "v", target: "r", className: "basis" }),
  );
  const next = report(
    events.slice(0, -1),
    [["a", "v", "INVOCATION"]],
    [],
    ["q"],
  );
  expect(
    traceLayout(next, next.events, "v").nodes.find((n) => n.id === "v")
      ?.className,
  ).toContain("origin");
});
test.each(["PROVIDED", "UNUSED"] as const)(
  "opening %s keeps the grant path to the retry",
  (kind) => {
    const events = [
      event("g", "AUTHORIZE"),
      event("s", "RETURN"),
      event("a", "ACCEPT"),
      event("r", "RETRY"),
    ];
    const v = report(
      events,
      [
        ["g", "s", "RUN"],
        ["g", "a", "RUN"],
        ["s", "a", kind],
        ["a", "r", "RETRY_OF"],
        ["g", "r", "RUN"],
      ],
      ["s"],
    );
    for (const visible of [events.filter((e) => e.id !== "s"), events]) {
      const { edges } = traceLayout(v, visible, "r");
      expect(edges).toContainEqual(
        expect.objectContaining({
          source: "g",
          target: "a",
          className: "grant",
        }),
      );
      expect(edges).toContainEqual(
        expect.objectContaining({
          source: "a",
          target: "r",
          className: "retry",
        }),
      );
    }
  },
);
