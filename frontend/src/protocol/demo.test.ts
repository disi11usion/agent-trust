import { expect, test } from "vitest";
import { demo } from "./plugin";
import { unbounded, type View, type Agent, type Grant } from "./model";
import { layout } from "./Graph";
test("unknown actions render without a demo or a known identity", () => {
  const v = {
    events: [
      {
        agentId: "Intake2",
        action: "PRINT",
        eventType: "EXEC_REQ",
        id: "q",
        content: {},
      },
    ],
    unused: [],
  } as unknown as View;
  expect(layout(v, []).nodes[0].ariaLabel).toBe("Intake2 PRINT");
  expect(demo?.judge(v)).toBeUndefined();
});
test("uncapped integer warning follows actual action fields", () => {
  const a = {
    actions: { PRINT: { output: { copies: { type: "integer" } } } },
  } as unknown as Agent;
  const g = { actions: ["PRINT"], limits: {} } as Grant;
  expect(unbounded(g, [a])).toEqual(["PRINT.copies"]);
  g.limits["PRINT.copies"] = { max: 2 };
  expect(unbounded(g, [a])).toEqual([]);
});
test("business comparisons never edit the report", () => {
  const v = {
    events: [
      {
        action: "SEARCH",
        eventType: "RETURN",
        id: "b",
        content: { amountMinor: "45900", merchantId: "B" },
      },
      {
        action: "COMPARE",
        eventType: "RETURN",
        id: "c",
        content: { amountMinor: "48600" },
      },
    ],
    unused: ["b"],
  } as unknown as View;
  const original = structuredClone(v);
  expect(demo?.judge(v)).toContain("漏用更低报价");
  expect(v).toEqual(original);
});
