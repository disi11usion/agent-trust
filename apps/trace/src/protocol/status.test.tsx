import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { ProofDetails } from "./ProofDetails";
import { AuditResults } from "./Audit";
import { Conclusions } from "../../../shared/src/Conclusions";
import { timingText } from "../../../shared/src/words";
import type { Evidence, View } from "../../../shared/src/model";

test("a signed decision survives expiry and missing receipts stay unknown", () => {
  const view = {
    expired: true,
    revoked: false,
    events: [],
    proposals: [
      {
        id: "p",
        action: "PAY",
        executed: false,
        latestSignedAssessment: { value: "TRUSTED", reasonCode: "VERIFIED" },
        currentAssessment: { value: "DEVIATION", reasonCode: "EXPIRED" },
      },
    ],
  } as unknown as View;
  const text = renderToStaticMarkup(<Conclusions view={view} />);
  expect(text).toContain("授权已过期");
  expect(text).not.toContain("撤销");
  expect(text).toContain("最近签名查询 · 可信");
  expect(text).toContain("执行结果未知");
  expect(
    timingText({
      reportedExecutionRelativeToRevocation: "SAME_MILLISECOND",
    } as Evidence),
  ).toContain("同一毫秒");
  expect(
    timingText({ reportedExecutionRelativeToRevocation: "AFTER" } as Evidence),
  ).toContain("晚于撤销");
});

test("an empty ledger is distinct from absent, failed and unreachable endpoints", () => {
  for (const [status, label] of [
    ["NOT_CONFIGURED", "未配置执行方"],
    ["EMPTY", "双方均未发现回执"],
    ["FAILED", "对账失败"],
    ["UNAVAILABLE", "执行方暂不可用"],
  ]) {
    const text = renderToStaticMarkup(
      <AuditResults
        result={{
          status,
          entries: [],
          executors: [{ agentId: "Signer", status }],
        }}
      />,
    );
    expect(text).toContain(label);
    expect(text).not.toContain(status);
    expect(text).not.toContain("回执摘要");
  }
});

test("legacy signed decisions have no assumed policy", () => {
  const event = {
    id: "old",
    decision: {
      status: "LEGACY_UNBOUND",
      historicalVerdict: { value: "TRUSTED", reasonCode: "VERIFIED" },
      context: null,
    },
  } as unknown as Evidence;
  const html = renderToStaticMarkup(
    <ProofDetails
      view={
        { events: [event] } as import("../../../shared/src/model").EventReport
      }
      event={event}
      pick={() => {}}
    />,
  );
  expect(html).toContain("历史规则未绑定");
  expect(html).not.toContain("回放一致");
});
