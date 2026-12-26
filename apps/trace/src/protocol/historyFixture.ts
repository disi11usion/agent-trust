import type { EventReport, Evidence } from "../../../shared/src/model";

// Identical actions and values, different signed contexts. Declaration 2 never received a grant.
export function history(
  count: number,
  version: number,
  unused = [1],
  focus = "receipt" + version,
) {
  const events: Evidence[] = [];
  const relations: EventReport["backwardTrace"]["relations"] = [];
  const grants = [];
  const add = (
    id: string,
    eventType: string,
    n: number,
    attemptId = id,
    action = eventType,
  ) => {
    events.push({
      id,
      eventType,
      authorizationVersion: n,
      effectiveAuthorizationVersion: n,
      attemptId,
      action,
      agentId: "Unknown",
      eventNo: events.length + 1,
      output: {},
      content: ["RETURN", "EXEC_RESULT", "EXEC_REQ"].includes(eventType)
        ? { value: "2" }
        : undefined,
    } as Evidence);
  };
  const link = (
    source: string,
    target: string,
    kind: (typeof relations)[number]["kind"],
  ) => relations.push({ source, target, kind });
  for (let n = 1; n <= count; n++) {
    if (n === 2) {
      add("extra", "REQUEST", 1);
      add("pending", "DECLARE", 1);
      link("root1", "extra", "REQUEST_CONTEXT");
      link("extra", "pending", "AUTHORIZATION");
    }
    const start = events.length;
    add("root" + n, n === 1 ? "ROOT" : "REQUEST", n - 1);
    if (n > 1) link("root1", "root" + n, "REQUEST_CONTEXT");
    add("decl" + n, "DECLARE", n - 1);
    add("grant" + n, "AUTHORIZE", n);
    link("root" + n, "decl" + n, "AUTHORIZATION");
    link("decl" + n, "grant" + n, "AUTHORIZATION");
    add("seed" + n, "RETURN", n);
    link("grant" + n, "seed" + n, "RUN");
    for (const key of ["a", "b", "other"]) {
      add(key + n, "RETURN", n, key + n, "SAMPLE");
      link("grant" + n, key + n, "RUN");
      if (key !== "other") link("seed" + n, key + n, "DATA");
    }
    add("req" + n, "EXEC_REQ", n);
    link("a" + n, "req" + n, "DATA");
    if (!unused.includes(n)) link("b" + n, "req" + n, "DATA");
    for (const id of ["first", "again"]) {
      add(id + n, "RECONFIRM", n);
      link("grant" + n, id + n, "AUTHORIZATION");
      link("req" + n, id + n, "CONFIRMS");
    }
    add("basis" + n, "VERDICT", n, "exec" + n);
    link("again" + n, "basis" + n, "RUN");
    link("req" + n, "basis" + n, "QUERY");
    add("receipt" + n, "EXEC_RESULT", n, "exec" + n);
    link("basis" + n, "receipt" + n, "EXECUTION_BASIS");
    if (n < count) add("revoke" + n, "REVOKE", n);
    grants.push({
      authorizationEventId: "grant" + n,
      authorizationVersion: n,
      declarationVersion: n === 1 ? 1 : n + 1,
      userRequestEventId: "root" + n,
      declarationEventId: "decl" + n,
      eventIds: events.slice(start).map((e) => e.id),
      unused: unused.includes(n) ? ["b" + n, "other" + n] : [],
    });
  }
  const g = grants[version - 1];
  const main = new Set(["root1", focus]);
  if (g) {
    main.add("root" + version);
    main.add("decl" + version);
    main.add("grant" + version);
    if (!focus.startsWith("grant")) {
      for (const id of ["seed", "a", "req"]) main.add(id + version);
      if (!unused.includes(version)) main.add("b" + version);
      if (focus.startsWith("receipt")) {
        main.add("again" + version);
        main.add("basis" + version);
      }
    }
  } else main.add("extra");
  const v = {
    events,
    authorizationHistory: grants,
    currentEventId: focus,
    unused: grants.at(-1)!.unused,
    authorizationContext: g
      ? {
          authorizationEventId: g.authorizationEventId,
          authorizationVersion: version,
        }
      : {},
    fieldGraph: { nodes: [] },
    driftAnalysis: { pathNodeIds: [], firstDrifts: [], observations: [] },
    backwardTrace: {
      focusEventId: focus,
      relations,
      gaps: [],
      ancestorEventIds: [...main].filter((id) => id !== focus),
      supportingEventIds: [],
      sideBranchEventIds: events
        .filter((e) => !main.has(e.id) && e.id !== focus)
        .map((e) => e.id),
    },
  } as unknown as EventReport;
  return { v, main: events.filter((e) => main.has(e.id)) };
}
