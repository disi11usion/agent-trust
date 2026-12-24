import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { FieldTable } from "./Fields";
import { Raw } from "./Raw";
import type { Evidence, Lineage, View } from "./model";

const caller = {
  kind: "CALLER_SUPPLIED",
  agentId: "Adapter",
  eventId: "call",
  field: "name",
} as const;
const line: Lineage = {
  field: "alias",
  actual: "example",
  state: "VERIFIED",
  origin: "copied",
  sources: { "input.name": "example" },
  sensitive: false,
  provenance: caller,
};
function table(overrides: Partial<Lineage> = {}, raw = false) {
  const view = {
    events: [
      { id: "call", eventNo: 7, eventType: "ACCEPT", agentId: "Adapter" },
    ],
  } as View;
  const event = {
    id: "answer",
    eventNo: 8,
    lineage: [{ ...line, ...overrides }],
  } as Evidence;
  return renderToStaticMarkup(
    <Raw value={raw}>
      <FieldTable event={event} view={view} pick={() => {}} />
    </Raw>,
  );
}

test("a signed parameter is a caller claim, not an independent witness", () => {
  const html = table();
  expect(html).toContain("与调用参数一致");
  expect(html).toContain("调用方提供");
  expect(html).toContain("Adapter");
  expect(html).toContain("#7");
  expect(html).not.toContain("签名回执见证");
});
test("a copy distinguishes its local check from a broken transfer", () => {
  const html = table({
    sources: { "previous.name": "example" },
    transfer: "DRIFT",
    provenance: { kind: "UNRESOLVED" },
    expectedProvenance: caller,
  });
  expect(html).toContain("与上游一致");
  expect(html).toContain("转交偏移");
  expect(html).toContain("来源无法确定");
  expect(html).toContain("预期值来源");
});
test.each([true, false])(
  "sensitive fields stay masked in raw mode %s",
  (raw) => {
    const html = table(
      {
        sensitive: true,
        actual: "private-actual",
        sources: { "input.name": "private-parameter" },
      },
      raw,
    );
    expect(html).not.toContain("private-");
    expect(html).toContain("已隐藏");
  },
);
