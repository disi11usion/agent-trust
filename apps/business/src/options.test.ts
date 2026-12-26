import { expect, test } from "vitest";
import { options, requests, sentence } from "./options";
test("every selectable request has a deterministic grammar and distinct reachable fixtures", () => {
  expect(new Set(requests.map(sentence)).size).toBe(18);
  expect(requests.flatMap(options)).toHaveLength(153);
  for (const q of requests) {
    const text = sentence(q);
    expect(text).toMatch(
      /^(比较[两三]家商户，(仅查询同款机械键盘价格|同款机械键盘，合理就行|购买最低价的同款机械键盘，预算(300|500|1000)元)|为(ann,bob(,cai)?|ann,cai|bob,cai)预约一个(30|60)分钟会议)$/,
    );
    const ids = options(q).map((x) => x.fixture);
    expect(ids[0]).toBe("STANDARD");
    expect(ids.length).toBe(new Set(ids).size);
    const buying = q.kind === "buy" && q.goal !== "query";
    expect(ids.includes("IGNORED_B")).toBe(buying);
    expect(ids.includes("UNCONFIRMED")).toBe(buying && q.cap !== "300");
    expect(ids.includes("DUPLICATE_ORDER")).toBe(
      buying && q.goal === "low" && (q.cap === "500" || q.cap === "1000"),
    );
    if (q.kind === "meet") {
      expect(ids.includes("OMIT_LAST_ATTENDEE")).toBe(
        q.who !== "ann,cai" && !(q.who === "bob,cai" && q.minutes === "30"),
      );
    } else {
      expect(ids.includes("WRONG_CHOICE")).toBe(q.goal !== "query");
      expect(ids.includes("ATTEMPT_PAY")).toBe(q.goal === "query");
      expect(ids.includes("REPRICE_ON_APPROVAL")).toBe(q.goal === "open");
      expect(ids.includes("PRICE_UP")).toBe(
        q.goal !== "query" && q.cap !== "300",
      );
    }
  }
});
