import {
  ArrowLeft,
  CheckCircle2,
  ChevronDown,
  RefreshCw,
  CornerUpLeft,
} from "lucide-react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { focusGrant, status } from "../../../shared/src/authorization";
import type { Evidence, EventReport } from "../../../shared/src/model";
import {
  points,
  shortCaption,
  caption,
  summary,
  traceUrl,
  CopyTraceLink,
} from "./ExecutionPoints";

export function TraceHeading({
  v,
  focus,
  reload,
}: {
  v: EventReport;
  focus: Evidence;
  reload: () => void;
}) {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const grant = focusGrant(v);
  const goal =
    v.declarations.find(
      (d) =>
        d.eventId ===
        (grant?.declarationEventId ??
          v.authorizationContext.declarationEventId),
    )?.declaration.goal ??
    v.events.find((e) => e.id === v.authorizationContext.userRequestEventId)
      ?.originalRequest ??
    v.originalRequest;
  const anchor = points(v).find((e) => e.id === params.get("from"));
  return (
    <div className="trace-header">
      <div className="topic">
        <div>
          <h1 tabIndex={-1} title={goal}>
            {goal}
          </h1>
          {grant && (
            <span className="version">
              授权 v{grant.authorizationVersion} · {status(grant)}
            </span>
          )}
        </div>
        <div className="meta">
          <small>任务 #{v.taskId.slice(0, 8)}</small>
          <small className="good">
            <CheckCircle2 />
            已复验 {v.events.length} 条证据
          </small>
          <span className="sr-only">{summary(v, focus)}</span>
        </div>
      </div>
      <div className="trace-actions">
        {anchor && anchor !== focus && (
          <Link className="back-key" to={traceUrl(v, anchor.id)}>
            <CornerUpLeft />
            <span>回到关键执行点 #{anchor.eventNo}</span>
          </Link>
        )}
        <label className="point">
          <span>追溯起点</span>
          <select
            aria-label="追溯起点"
            value={focus.id}
            onChange={(e) =>
              navigate(traceUrl(v, e.target.value), {
                preventScrollReset: true,
              })
            }
          >
            {v.events.map((e) => (
              <option key={e.id} value={e.id}>
                {e === focus ? shortCaption(e) : caption(e)}
              </option>
            ))}
          </select>
          <ChevronDown />
        </label>
        <Link
          title="返回完整任务"
          aria-label="返回完整任务"
          to={
            "/" +
            v.taskId +
            (grant && grant.authorizationVersion !== v.version
              ? "?version=" + grant.authorizationVersion
              : "")
          }
        >
          <ArrowLeft />
          <span>返回完整任务</span>
        </Link>
        <CopyTraceLink key={focus.id} />
        <button title="重新核验" aria-label="重新核验" onClick={reload}>
          <RefreshCw />
          <span className="sr-only">重新核验</span>
        </button>
      </div>
    </div>
  );
}
