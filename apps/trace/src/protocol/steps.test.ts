import { expect, test } from "vitest";
import { following } from "./steps";
import type { EventReport } from "../../../shared/src/model";
test("only immediate downstream calls and explicit waiting states are previewed", () => {
  const v = {
    currentEventId: "a",
    proposals: [],
    events: [
      { id: "a", attemptId: "1" },
      { id: "b", attemptId: "2" },
      { id: "c", attemptId: "3" },
    ],
    backwardTrace: {
      relations: [
        { source: "a", target: "b", kind: "DATA" },
        { source: "b", target: "c", kind: "DATA" },
        { source: "a", target: "c", kind: "DATA" },
      ],
    },
  } as unknown as EventReport;
  expect(following(v)).toEqual(["b"]);
});

test("offered but unused inputs have no successor, even alongside a signed result", () => {
  const report = {
    currentEventId: "a",
    events: [
      { id: "a", attemptId: "1" },
      { id: "call", attemptId: "2", eventType: "ACCEPT" },
      { id: "result", attemptId: "2", content: {} },
    ],
    backwardTrace: {
      relations: [
        { source: "a", target: "call", kind: "PROVIDED" },
        { source: "a", target: "result", kind: "UNUSED" },
      ],
    },
  } as unknown as EventReport;
  expect(following(report)).toEqual([]);
});

test("parallel calls remain distinct, execution shows its actual basis before its receipt", () => {
  const v = {
    currentEventId: "a",
    events: [
      { id: "a", attemptId: "1" },
      { id: "call", attemptId: "2", eventType: "ACCEPT" },
      { id: "basis", attemptId: "2", eventType: "VERDICT" },
      {
        id: "receipt",
        attemptId: "2",
        eventType: "EXEC_RESULT",
        content: {},
        executionBinding: { verdictEventId: "basis" },
      },
      { id: "other", attemptId: "3", content: {} },
    ],
    backwardTrace: {
      relations: [
        { source: "a", target: "call", kind: "EXECUTION" },
        { source: "a", target: "other", kind: "DATA" },
        { source: "call", target: "basis", kind: "INVOCATION" },
        { source: "basis", target: "receipt", kind: "EXECUTION_BASIS" },
      ],
    },
  } as unknown as EventReport;
  expect(following(v)).toEqual(["basis", "other"]);
  v.currentEventId = "basis";
  expect(following(v)).toEqual(["receipt"]);
  v.currentEventId = "receipt";
  expect(following(v)).toEqual([]);
});
