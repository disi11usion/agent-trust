import { expect, test } from "vitest";
import { layout } from "./layout";
import { unbounded, type Agent, type Grant, type View } from "./model";
import { demo } from "./plugin";
import { steps, YOU } from "./story";
import { notices, trace } from "./trace";
import { agentName, conclusion, fieldName, valueText } from "./words";

const view = (value: object) =>
  ({
    events: [],
    unused: [],
    proposals: [],
    declarations: [],
    ...value,
  }) as unknown as View;
const quote = (id: string, amountMinor: string, merchantId: string) => ({
  id,
  eventNo: 1,
  agentId: "SearchAgent-" + merchantId,
  action: "SEARCH",
  eventType: "RETURN",
  attemptId: id,
  content: { amountMinor, merchantId },
});
const choice = {
  id: "c",
  eventNo: 3,
  agentId: "ComparisonAgent",
  action: "COMPARE",
  eventType: "RETURN",
  attemptId: "c",
  used: ["a"],
  content: { amountMinor: "48600", merchantId: "A" },
};

test("unknown actions render without a demo or a known identity", () => {
  const v = view({
    events: [
      {
        agentId: "Intake2",
        action: "PRINT",
        eventType: "EXEC_REQ",
        id: "q",
        content: {},
      },
    ],
  });
  expect(layout(v, []).nodes[0].ariaLabel).toBe("Intake2 PRINT");
  expect(steps(v)[0].text).toBe("PRINT，上报了结果");
  expect(demo?.judge(v)).toBeUndefined();
  expect(agentName("Intake2")).toBe("Intake2");
  expect(fieldName("copies")).toBe("copies");
});
test("uncapped integer warning follows actual action fields", () => {
  const a = {
    actions: { PRINT: { output: { copies: { type: "integer" } } } },
  } as unknown as Agent;
  const g = { actions: ["PRINT"], limits: {} } as unknown as Grant;
  expect(unbounded(g, [a])).toEqual(["PRINT.copies"]);
  g.limits["PRINT.copies"] = { max: 2 };
  expect(unbounded(g, [a])).toEqual([]);
});
test("business comparisons never edit the report", () => {
  const v = view({
    events: [quote("a", "48600", "A"), quote("b", "45900", "B"), choice],
    unused: ["b"],
  });
  const original = structuredClone(v);
  expect(demo?.judge(v)).toMatchObject({
    tone: "wait",
    title: "漏用了更低的报价",
  });
  expect(v).toEqual(original);
  v.unused = [];
  expect(demo?.judge(v)?.title).toBe("没有选最低价");
  expect(notices(v)).toEqual([]);
});
test("an unused result stays a side node without an edge into the choice", () => {
  const v = view({
    events: [
      { id: "g", eventType: "AUTHORIZE", agentId: "USER" },
      quote("b", "45900", "B"),
      quote("a", "48600", "A"),
      choice,
    ],
    unused: ["b"],
  });
  const { nodes, edges } = layout(v, []);
  const node = (id: string) => nodes.find((n) => n.id === id)!;
  expect(node("b").className).toBe("side-node");
  expect(node("a").position.x).toBeLessThan(node("b").position.x);
  expect(node("c").position.y).toBeGreaterThan(node("a").position.y);
  expect(edges.map((e) => e.source + e.target)).toEqual([
    YOU + "b",
    YOU + "a",
    "ac",
  ]);
  expect(steps(v).map((s) => s.text)).toEqual([
    "确认授权",
    "B 家到手价 459 元",
    "A 家到手价 486 元",
    "用了 A 的报价，选 A 家",
  ]);
});
test("a field is followed back through every hand-over", () => {
  const field = (state: string, sources: object, actual: string) => ({
    lineage: [{ field: "payee", state, sources, actual }],
  });
  const v = view({
    events: [
      { id: "call" },
      { id: "s", ...field("VERIFIED", { "input.payee": "A" }, "A") },
      { id: "p", ...field("PARAMETER_DRIFT", { "s.payee": "A" }, "B") },
    ],
  });
  v.fieldGraph = {
    nodes: ["call", "s", "p"].map((id) => ({
      id,
      eventId: id,
      field: "payee",
      position: id === "call" ? "PARAMETER" : "OUTPUT",
      agentId: "A",
      sensitive: false,
      value: "A",
    })),
    edges: [
      {
        source: "call",
        target: "s",
        kind: "CALL_PARAMETER",
        meaning: "MATCHED",
        reference: "input.payee",
        transfer: null,
      },
      {
        source: "s",
        target: "p",
        kind: "COPIED_FROM",
        meaning: "EXPECTED",
        reference: "SEARCH.payee",
        transfer: "MATCHED",
      },
    ],
    issues: [],
  };
  const hops = trace(v, v.events[2], "payee");
  expect(hops.map((h) => h.event.id)).toEqual(["s", "p"]);
  expect(hops[0].outside).toEqual([["input", "payee", "A"]]);
  expect(hops[1].lineage.actual).toBe("B");
});
test("conclusions separate a pending confirmation from a refusal", () => {
  const proposal = (value: string, canConfirm = false) =>
    ({ canConfirm, assessment: { value, reasonCode: "" } }) as never;
  expect(conclusion(proposal("TRUSTED")).label).toBe("可信");
  expect(conclusion(proposal("NEEDS_APPROVAL", true)).label).toBe("等你确认");
  expect(conclusion(proposal("INCOMPLETE")).label).toBe("证据不完整");
  expect(conclusion(proposal("DEVIATION")).label).toBe("不可信");
});
test("hidden values never reach the screen", () => {
  expect(valueText("payee", null)).toBe("已隐藏");
  expect(valueText("amountMinor", "48600")).toBe("486 元");
});
