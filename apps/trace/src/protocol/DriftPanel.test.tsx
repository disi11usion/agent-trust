import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { Comparison } from "./DriftPanel";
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
