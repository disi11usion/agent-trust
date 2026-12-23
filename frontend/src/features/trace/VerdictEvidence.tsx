import { Button } from "@heroui/react";
import type { Event, Review } from "../../lib/model";
import { fieldNames } from "./fieldNames";
const resultLabel: Record<string, string> = {
  NOT_REQUESTED: "未提出执行申请",
  UNKNOWN: "无法核验",
  COMMITTED: "已执行",
  BLOCKED: "已拦截",
  PROPOSED: "仅提出申请",
  WAITING_APPROVAL: "待人工确认",
};

export type VerdictProps = {
  review: Review;
  byId: ReadonlyMap<string, Event>;
  select: (id: string) => void;
};

export function Findings({ review, byId, select }: VerdictProps) {
  const { report: r, historicalAssessment: a } = review;
  return (
    <>
      {(
        a?.findings ??
        r.anomalies.filter(
          (f) => f.expected || f.code !== r.current.output.error,
        )
      )
        .filter((f) => !f.code.startsWith("MISSING_") || !!f.eventId)
        .map((finding, i) => {
          const node = finding.eventId ? byId.get(finding.eventId) : undefined;
          const source = finding.expected
            ? byId.get(finding.expected)
            : undefined;
          return (
            <div key={i} className="finding">
              {node ? (
                <button onClick={() => select(node.id)}>
                  {node.id === a?.firstDeviation ? "首次偏移" : "相关事件"} #
                  {node.eventNo} · {finding.code}
                </button>
              ) : (
                finding.code
              )}
              {finding.affectedFields.length > 0 && (
                <p>
                  {finding.agentId} · 涉及{" "}
                  {finding.affectedFields
                    .map((f) => fieldNames[f] ?? f)
                    .join("、")}
                </p>
              )}
              {source && finding.code.startsWith("OMITTED_") ? (
                <button onClick={() => select(source.id)}>
                  {finding.code === "OMITTED_ATTENDEE"
                    ? "遗漏的日程"
                    : "遗漏的报价"}{" "}
                  #{source.eventNo} · {source.agentId}
                </button>
              ) : (
                finding.expected && (
                  <div>
                    {finding.expected === finding.actual
                      ? `取值 ${finding.actual}，来源无法核实`
                      : `预期 ${finding.expected} → 实际 ${finding.actual ?? "缺失"}`}
                  </div>
                )
              )}
              {finding.evidenceIds.length > 1 && (
                <details>
                  <summary>支持证据</summary>
                  {finding.evidenceIds
                    .map((id) => byId.get(id))
                    .map(
                      (e) =>
                        e && (
                          <Button
                            key={e.id}
                            size="sm"
                            variant="ghost"
                            onPress={() => select(e.id)}
                          >
                            #{e.eventNo} {e.agentId} · {e.eventType}
                          </Button>
                        ),
                    )}
                </details>
              )}
            </div>
          );
        })}
    </>
  );
}

// Keep ledger reconciliation separate from the historical decision.
export function Execution({ review, byId, select }: VerdictProps) {
  const external = review.report.root?.schemaVersion === 3;
  return (
    <>
      <p className="outcome" data-phase={review.execution.status}>
        后续执行核对 · {resultLabel[review.execution.status]}{" "}
        {review.execution.resource}
      </p>
      {!review.execution.fullHistoryVerified && (
        <p className="bad">完整任务未通过核验</p>
      )}
      {review.execution.findings.map((f, i) => (
        <div className="bad" key={i}>
          台账差异 ·{" "}
          {f.affectedFields.map((name) => fieldNames[name] ?? name).join("、")}
          　预期 {f.expected} → 实际 {f.actual}
          {f.evidenceIds
            .filter((id) => byId.has(id))
            .map((id) => (
              <Button
                key={id}
                size="sm"
                variant="ghost"
                onPress={() => select(id)}
              >
                核对申请 #{byId.get(id)?.eventNo}
              </Button>
            ))}
        </div>
      ))}
      {review.execution.gaps.map((gap) => (
        <p key={gap} className="bad">
          {gap}
        </p>
      ))}
      <details>
        <summary>{external ? "结论与回执" : "网关记录"}</summary>
        <p>
          {external ? "结论" : "裁决"}事件 {review.execution.verdictId ?? "—"}
        </p>
        <p>
          {external ? "回执" : "结果"}事件 {review.execution.resultId ?? "—"}
        </p>
      </details>
    </>
  );
}
