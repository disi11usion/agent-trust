import { runLabels, type Run } from "../../lib/run";

export function RunStatus({ run }: { run: Run }) {
  const { state, version, outcome, reason, gaps, assessment } = run;
  return (
    <div
      className="confirmation wrap-anywhere"
      role="status"
      aria-label="编排进度"
    >
      <p>
        <b>
          编排{runLabels[state]} · v{version}
        </b>
        {outcome &&
          (outcome === "COMPLETED" ? " · 编排方报告完成" : " · 编排方报告失败")}
        {reason && " · " + reason}
      </p>
      {assessment && (
        <p data-decision={assessment.decision}>
          下单申请评估 · {assessment.decision} · {assessment.reasonCode}
        </p>
      )}
      <p className={gaps.length ? "bad" : undefined}>
        证据缺口 · {gaps.length ? gaps.join("、") : "暂未发现"}
      </p>
      <p>本轮不下单、不付款。执行将在下一步迁移。</p>
    </div>
  );
}
