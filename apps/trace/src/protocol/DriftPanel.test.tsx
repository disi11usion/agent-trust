import { MemoryRouter } from "react-router";
import { BranchTools } from "./BranchTools";
import type { EventReport } from "../../../shared/src/model";

import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { Comparison, DriftPanel } from "./DriftPanel";
import type { Observation } from "../../../shared/src/drift";

test("comparison masks the entire triple before formatting or rendering", () => {
  const o = {
    original: "private-old",
    forwarded: "private-transfer",
    actual: "private-result",
    sensitive: true,
  } as Observation;
  const html = renderToStaticMarkup(<Comparison o={o} />);
  expect(html).not.toContain("private-");
  expect(html.match(/已隐藏/g)).toHaveLength(3);
});
test("a missing transfer is not displayed as a value", () => {
  const o = {
    sourceField: "alias",
    original: "same",
    forwarded: null,
    actual: "new",
  } as Observation;
  const html = renderToStaticMarkup(<Comparison o={o} />);
  expect(html).toContain("无对应记录");
  expect(html).toContain("same");
  expect(html).toContain("new");
});

test("historical basis, transfer gaps and drift boundaries tell one story", () => {
  const gaps = ["value", "alias"].map((field) => ({
    eventId: "order",
    field,
    sourceEventId: "q",
    callEventId: "call",
    reference: "QUOTE." + field,
    reason: "MISSING_TRANSFER",
  }));
  const v = {
    currentEventId: "receipt",
    taskId: "task",
    authorizationContext: { verdictEventId: "signed" },
    events: [
      { id: "signed", output: { value: "TRUSTED" } },
      { id: "order", eventNo: 6 },
      { id: "receipt", eventNo: 7 },
      { id: "call", eventNo: 5 },
      { id: "q", eventNo: 4 },
    ],
    backwardTrace: {
      gaps,
      ancestorEventIds: [],
      supportingEventIds: [],
      sideBranchEventIds: [],
    },
    fieldGraph: { nodes: [{ id: "node", eventId: "order" }] },
    driftAnalysis: {
      firstDrifts: [],
      observations: [],
      affectedFields: [],
      affectedCalls: [],
      affectedExecutions: [],
      callDifferences: [],
      roots: ["node"],
      boundaries: gaps.map((g) => ({ ...g, target: "node" })),
    },
  } as unknown as EventReport;
  const noop = () => {};
  const html = renderToStaticMarkup(
    <MemoryRouter>
      <BranchTools
        v={v}
        visible={v.events}
        extra={false}
        side={false}
        locate={noop}
        pick={noop}
        showSide={noop}
        showExtra={noop}
      />
      <DriftPanel view={v} inspect={noop} />
    </MemoryRouter>,
  );
  for (const text of [
    "2 处字段转交证据缺口",
    "历史结论已通过签名核验",
    "登记 #5",
    "field=value",
    "field=alias",
    "有证据缺口，未定位到字段偏移",
    "转交字段缺失",
  ])
    expect(html).toContain(text);
  expect(html).not.toMatch(/主路径未发现证据缺口|证据完整|首次可观察偏移/);
});
