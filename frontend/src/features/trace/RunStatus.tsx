import { runLabels, type Run } from "../../lib/run";

const targets: Record<string, string> = {
  CREATE_ORDER: "下单",
  BOOK_MEETING: "预订",
};

/** The orchestrator's own account. The conclusion above relies on platform evidence instead. */
export function RunStatus({ run }: { run: Run }) {
  const { state, version, outcome, reason, gaps, assessment, executions } = run;
  const target = executions?.find((e) => e.requestId === run.requestId)?.action;
  return (
    <div
      className="run-status wrap-anywhere"
      role="status"
      aria-label="编排进度"
    >
      <span>
        编排{runLabels[state]} · v{version}
        {outcome &&
          (outcome === "COMPLETED" ? " · 编排方报告完成" : " · 编排方报告失败")}
        {reason && " · " + reason}
      </span>
      {assessment && (
        <span>
          {targets[target ?? "CREATE_ORDER"]}评估 {assessment.decision}
        </span>
      )}
      {run.paymentAssessment && (
        <span>付款评估 {run.paymentAssessment.decision}</span>
      )}
      <span className={gaps.length ? "bad" : undefined}>
        证据缺口 {gaps.length ? gaps.join("、") : "暂未发现"}
      </span>
    </div>
  );
}
