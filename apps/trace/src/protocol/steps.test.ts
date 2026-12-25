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
