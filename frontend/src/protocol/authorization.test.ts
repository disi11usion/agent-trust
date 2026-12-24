import { expect, test } from "vitest";
import {
  declarationLabel,
  status,
  versionView,
  type GrantHistory,
} from "./authorization";
import type { View } from "./model";

const first = {
  authorizationVersion: 1,
  authorizationEventId: "a",
  declarationEventId: "d1",
  userRequestEventId: "u1",
  eventIds: ["d1", "a", "p"],
  revocationEventId: "r",
  successorEventId: "b",
  expired: false,
} as GrantHistory;
const v = {
  version: 2,
  events: [
    { id: "u1", originalRequest: "first" },
    { id: "a", authorization: { grant: { actions: ["BUY"] } } },
    { id: "d1" },
    { id: "p" },
    { id: "u2" },
    { id: "b" },
  ],
  authorizationHistory: [first],
  declarations: [
    { eventId: "d1", authorizationEventId: "a", declaration: { version: 1 } },
    {
      eventId: "d2",
      declaration: { version: 2 },
      expands: false,
      authorizationEventId: null,
    },
  ],
  proposals: [{ id: "current", canConfirm: true }],
} as unknown as View;

test("historical browsing excludes every current operation and keeps the original request", () => {
  const projected = versionView(v, first);
  expect(projected.proposals).toEqual([]);
  expect(projected.events.map((e) => e.id)).toEqual(["u1", "a", "d1", "p"]);
  expect(projected.originalRequest).toBe("first");
  expect(projected.declarations).toEqual([v.declarations[0]]);
  expect(v.proposals[0].canConfirm).toBe(true);
});
test("expiry, revocation and succession are independent observations", () => {
  expect(status(first)).toBe("已撤销 · 已有后续授权");
  expect(
    status({
      ...first,
      expired: true,
      revocationEventId: null,
      successorEventId: null,
    }),
  ).toBe("已过期");
  expect(status({ ...first, expired: true })).toBe(
    "已撤销 · 已过期 · 已有后续授权",
  );
});
test("a declaration alone cannot create a grant", () => {
  const d = v.declarations[1];
  expect(declarationLabel(v, d)).toContain("仅记录");
  expect(declarationLabel(v, { ...d, expands: true })).toContain(
    "尚未形成授权",
  );
  expect(declarationLabel(v, v.declarations[0])).toContain("已形成授权 v1");
});
