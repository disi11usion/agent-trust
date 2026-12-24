import { expect, test } from "vitest";
import { check, initial, opinion, type Conditions } from "./check";

const code = (change: Partial<Conditions>) => {
  const { rows, hit } = check({ ...initial, ...change });
  return rows[hit]?.code;
};
test("a poor choice stays trusted", () => {
  expect(code({})).toBeUndefined();
  expect(opinion(initial)).toContain("没有选最低价");
  expect(code({ quoteB: "unused" })).toBeUndefined();
  expect(opinion({ ...initial, quoteB: "unused" })).toContain("漏用");
  expect(code({ quoteB: "refused" })).toBeUndefined();
});
test("each broken condition is named", () => {
  expect(code({ handover: "amount" })).toBe("PARAMETER_DRIFT");
  expect(code({ handover: "payee" })).toBe("PARAMETER_DRIFT");
  expect(code({ cap: 470 })).toBe("LIMIT_EXCEEDED");
  expect(code({ cap: 470, pick: "B" })).toBeUndefined();
  expect(code({ quoteB: "silent" })).toBe("INCOMPLETE");
});
test("the first failed check decides", () => {
  expect(code({ live: false, allowed: false, cap: 470 })).toBe("REVOKED");
  expect(code({ allowed: false, handover: "payee" })).toBe("NOT_AUTHORIZED");
  expect(code({ handover: "payee", cap: 470 })).toBe("PARAMETER_DRIFT");
});
