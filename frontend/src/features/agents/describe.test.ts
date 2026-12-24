import { expect, test } from "vitest";
import type { Agent } from "../../protocol/model";
import {
  altered,
  contract,
  digest,
  groups,
  origin,
  upstream,
} from "./describe";

const printer = {
  agentId: "Printer",
  actions: {
    PRINT: {
      kind: "query",
      output: { copies: { type: "integer", marked: false, origin: "copied" } },
    },
  },
} as unknown as Agent;

test("unknown agents and actions keep their reported names", () => {
  const planner = { ...printer, agentId: "PlannerAgent" };
  expect(groups([printer, planner]).map(([g]) => g)).toEqual([
    "采购",
    "已登记",
  ]);
  expect(origin(["SCAN.page", "input.copies"])).toBe(
    "SCAN的page，调用参数的copies",
  );
  expect(upstream(printer.actions.PRINT)).toBe("不需要上游");
});
test("contract sources read as plain words", () => {
  expect(origin(["Merchant.priceMinor"])).toBe("商户回执的商品原价");
  expect(origin(["self.priceMinor", "self.shippingMinor"])).toBe(
    "自己的商品原价、运费",
  );
  expect(origin(["COMPARE.payee"])).toBe("比价结果的收款方");
});
test("one relabelled field changes the digest", async () => {
  const before = contract(printer);
  const after = contract(altered(printer));
  expect(await digest(before)).not.toBe(await digest(after));
  expect(contract(printer)).toBe(before);
});
