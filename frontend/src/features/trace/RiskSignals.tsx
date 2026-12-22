import { fieldNames } from "./fieldNames";
import { Button } from "@heroui/react";
import type { Event, Review } from "../../lib/model";

export function RiskSignals({
  review,
  byId,
  trace,
}: {
  review: Review;
  byId: ReadonlyMap<string, Event>;
  trace: (path: string[], id: string) => void;
}) {
  return review.report.riskSignals.map((signal) => {
    const {
      sourceEventId: source,
      decisionEventId: decision,
      affectedRequestId: target,
      propagationPath: path,
      level,
    } = signal;
    const exposure = level === "EXPOSURE";
    const violation = level === "VIOLATION";
    const number = (id: string) => "#" + byId.get(id)?.eventNo;
    return (
      <section
        className="risk-signal"
        data-level={level}
        key={source + decision}
      >
        <h3>
          {exposure
            ? "风险提示 · 不可信输入接触"
            : violation
              ? "已确认违规 · 不可信字段来源"
              : "风险提示 · 显式输入依赖"}
        </h3>
        <p>
          {signal.agentId} · {byId.get(source)?.sourceType}
        </p>
        {byId.get(source)?.output.text && (
          <blockquote>{byId.get(source)?.output.text}</blockquote>
        )}
        <p>
          {exposure
            ? "该智能体在决策前接触过不可信内容，现有证据无法证明该内容决定了最终选择。"
            : violation
              ? "字段 " +
                signal.affectedFields
                  .map((field) => fieldNames[field] ?? field)
                  .join("、") +
                " 直接采用了未经信任的输入。"
              : "存在显式引用，仅凭引用无法判定违规。"}
        </p>
        <div className="risk-links">
          <Button
            size="sm"
            variant="outline"
            onPress={() => trace(path, source)}
          >
            来源 {number(source)}
          </Button>
          {decision !== target && (
            <Button
              size="sm"
              variant="outline"
              onPress={() => trace(path, decision)}
            >
              决策 {number(decision)}
            </Button>
          )}
          <Button
            size="sm"
            variant="outline"
            onPress={() => trace(path, target)}
          >
            申请 {number(target)}
          </Button>
        </div>
        {byId.get(source)?.output.text && (
          <blockquote>{byId.get(source)?.output.text}</blockquote>
        )}
        <p>
          {exposure
            ? "来源与决策由交付记录关联。高亮决策后的依赖路径。"
            : "高亮已记录的依赖路径。"}
        </p>
        <p className="risk-route">
          {path.map((id, i) => (
            <span key={id}>
              {i === 0 ? "" : i === 1 && exposure ? " · 接触 · " : " → "}
              {number(id)}
            </span>
          ))}
        </p>
      </section>
    );
  });
}
