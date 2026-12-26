import { Link } from "react-router";
import { fieldUrl } from "../../../shared/src/fieldGraph";
import { callState, fieldName } from "../../../shared/src/words";
import type { Evidence, EventReport } from "../../../shared/src/model";
import { caption } from "./ExecutionPoints";
export function BranchTools({
  v,
  visible,
  side,
  extra,
  showSide,
  showExtra,
  locate,
  pick,
}: {
  v: EventReport;
  visible: Evidence[];
  side: boolean;
  extra: boolean;
  showSide: (on: boolean) => void;
  showExtra: (on: boolean) => void;
  locate: (id: string) => void;
  pick: (id: string) => void;
}) {
  const t = v.backwardTrace,
    focus = v.events.find((e) => e.id === v.currentEventId)!;
  const missing = t.gaps.filter((g) => g.reason === "MISSING_TRANSFER");
  const number = (id?: string) => v.events.find((e) => e.id === id)?.eventNo;
  const basis = v.events.find(
    (e) =>
      e.id ===
      (focus.executionBinding?.verdictEventId ??
        v.authorizationContext.verdictEventId ??
        focus.id),
  );
  return (
    <>
      <div className="button-row">
        <b>上游 {t.ancestorEventIds.length} 条</b>
        <button
          className="choice"
          aria-pressed={side}
          onClick={() => {
            showSide(!side);
            pick(focus.id);
          }}
        >
          旁支证据 {t.sideBranchEventIds.length}
        </button>
        <button
          className="choice"
          aria-pressed={extra}
          onClick={() => {
            showExtra(!extra);
            pick(focus.id);
          }}
        >
          辅助证据 {t.supportingEventIds.length}
        </button>
        {!!missing.length && (
          <strong className="bad">
            主路径存在 {missing.length} 处字段转交证据缺口。
          </strong>
        )}
        {missing.length > 0 && basis?.output.value === "TRUSTED" && (
          <small>
            历史结论已通过签名核验。按当前规则，仍有字段缺少转交记录。
          </small>
        )}
        {t.gaps.length ? (
          t.gaps.map((g) =>
            g.reason === "MISSING_TRANSFER" && g.callEventId && g.field ? (
              <span
                key={[g.eventId, g.sourceEventId, g.field, g.reference].join(
                  ":",
                )}
              >
                <button className="bad" onClick={() => locate(g.callEventId!)}>
                  登记 #{number(g.callEventId)} 缺少来自 #
                  {number(g.sourceEventId)} 的 {g.reference}
                </button>{" "}
                <Link to={fieldUrl(v, v.currentEventId, g.eventId, g.field)}>
                  查看 #{number(g.eventId)} {fieldName(g.field)} 的字段依赖
                </Link>
              </span>
            ) : (
              <button
                key={g.eventId + g.reason}
                className="bad"
                onClick={() => locate(g.eventId)}
              >
                缺口 #{v.events.find((e) => e.id === g.eventId)?.eventNo} ·{" "}
                {g.reason === "MISSING"
                  ? "来源缺失"
                  : callState(g.reason).label}
              </button>
            ),
          )
        ) : (
          <small>主路径未发现证据缺口</small>
        )}
      </div>
      {extra && (
        <section className="panel">
          <h2>辅助核验证据</h2>
          <p className="muted">
            列出相关确认、其他查询和冲突记录。点击查询可查看是否有回执引用。
          </p>
          <div className="button-row">
            {visible
              .filter((e) => t.supportingEventIds.includes(e.id))
              .map((e) => (
                <button
                  key={e.id}
                  className="choice"
                  onClick={() => locate(e.id)}
                >
                  {caption(e)}
                </button>
              ))}
          </div>
        </section>
      )}
    </>
  );
}
