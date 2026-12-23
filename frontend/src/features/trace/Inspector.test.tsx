import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test, vi } from "vitest";
import type { Event, Review } from "../../lib/model";
import { Inspector } from "./Inspector";

function inspector(schemaVersion: number) {
  const external = schemaVersion === 3;
  const root = {
    id: "root",
    eventType: "ROOT",
    schemaVersion,
    output: external ? { flow: "external" } : {},
  } as Event;
  const current = {
    id: "order",
    eventNo: 4,
    agentId: "OrderAgent",
    schemaVersion,
  } as Event;
  const events = [root, current];
  if (external)
    events.push({
      id: "end",
      eventNo: 9,
      eventType: "RUN_END",
      authorizationVersion: 2,
    } as Event);
  const review = {
    rules: { status: "MATCH" },
    recordedFindings: [],
    decisionDetailsStatus: "ABSENT",
    execution: { fullHistoryVerified: true, findings: [], gaps: [] },
    historicalAssessment: { decision: "ALLOW", reasonCode: "OK", findings: [] },
    report: {
      root,
      current,
      executionTimeline: events,
      parameterPaths: {},
      riskSignals: [],
      missingEvidence: [],
      participants: [],
      integrity: { unverifiedSegments: [] },
      evidenceSnapshot: "last-hash",
    },
  } as unknown as Review;
  const client = new QueryClient();
  if (external)
    client.setQueryData(
      ["calls", "task", false, "end"],
      ["NO_STOCK", "NO_QUOTE", "RESULT_UNKNOWN"].map((toolStatus) => ({
        attemptId: toolStatus,
        toolName: "search",
        toolStatus,
      })),
    );
  return renderToStaticMarkup(
    <QueryClientProvider client={client}>
      <Inspector
        taskId="task"
        allEvents={events}
        graph={{ events, dependencies: [], decisions: [] }}
        review={review}
        busy={false}
        jump={vi.fn()}
        traceRisk={vi.fn()}
        select={vi.fn()}
        trace={vi.fn()}
      />
    </QueryClientProvider>,
  );
}

test("schema 3 distinguishes the reviewed order from the last snapshot event", () => {
  const html = inspector(3);
  expect(html).toContain("复验目标 #4");
  expect(html).toContain("完整任务快照 · 截至 #9");
  expect(html).toContain("完整任务摘要 last-hash");
  expect(html).not.toContain("历史前缀");
});

test("merchant observations reflect the current graph and the reported failures", () => {
  const html = inspector(3);
  expect(html).toContain("商户侧结果以签名回执和对账为准");
  expect(html).not.toContain("未取得工具侧独立回执");
  for (const status of ["缺货", "未提供报价", "未能确认结果"])
    expect(html).toContain(status);
});

test("internal reports keep the prefix and tool observation labels", () => {
  const html = inspector(2);
  expect(html).toContain("历史前缀 · 截至 #4");
  expect(html).toContain("前缀摘要 last-hash");
  expect(html).toContain("未取得工具侧独立回执");
});
