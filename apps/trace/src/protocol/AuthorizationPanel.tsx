import { Link } from "react-router";
import {
  evidenceText,
  byVersion,
  declarationLabel,
  status,
  title,
  type GrantHistory,
} from "../../../shared/src/authorization";
import { Limits } from "../../../shared/src/Consent";
import { typeText } from "./Evidence";
import { timestamp } from "./ExecutionBasis";
import { traceUrl } from "./ExecutionPoints";
import type { Evidence, View } from "../../../shared/src/model";
import {
  actionName,
  agentName,
  verdictText,
  reasonText,
} from "../../../shared/src/words";

type Props = {
  view: View;
  grant: GrantHistory;
  inspect?: (id: string) => void;
};
function fact(v: View, e: Evidence) {
  const g = byVersion(v, e);
  if (e.eventType === "DECLARE")
    return declarationLabel(
      v,
      v.declarations.find((d) => d.eventId === e.id)!,
    );
  if (e.eventType === "AUTHORIZE" && g) return title(g);
  if (e.eventType === "REQUEST") return "补充或重发原文";
  if (e.eventType === "VERDICT")
    return (
      actionName(e.action) +
      " · " +
      verdictText(e.output.value) +
      " / " +
      reasonText(e.output.reasonCode)
    );
  if (e.eventType === "RECONFIRM")
    return (
      "再次确认申请 #" +
      v.events.find((x) => x.id === e.mandate?.confirmedRequestEventId)?.eventNo
    );
  if (e.eventType === "EXEC_RESULT")
    return (
      actionName(e.action) +
      (e.afterRevocation ? " · 撤销后收到回执" : " · 已收到执行回执")
    );
  return (
    typeText(e.eventType) +
    (e.action === e.eventType ? "" : " · " + actionName(e.action))
  );
}

export function AuthorizationPanel({ view: v, grant: g, inspect }: Props) {
  const byId = (id: string) => v.events.find((e) => e.id === id)!;
  const request = byId(g.userRequestEventId);
  const auth = byId(g.authorizationEventId);
  const declaration = v.declarations.find(
    (d) => d.eventId === g.declarationEventId,
  )!;
  const latest = v.declarations.at(-1);
  const next = g.successorEventId && byId(g.successorEventId);
  const jump = (e: Evidence, label: string) =>
    inspect ? (
      <button className="jump" onClick={() => inspect(e.id)}>
        {label} #{e.eventNo}
      </button>
    ) : (
      <Link to={traceUrl(v, e.id)}>
        {label} #{e.eventNo}
      </Link>
    );
  return (
    <>
      <div className="grant-links">
        {jump(request, request.eventType === "ROOT" ? "最初原文" : "补充原文")}
        {jump(byId(g.declarationEventId), "签名声明")}
        {jump(auth, "用户授权")}
      </div>
      <p className="say">{request.originalRequest}</p>
      <p>
        {evidenceText(g.userAction)}
        {g.userAction?.clientId && " · " + g.userAction.clientId}
      </p>
      <p>
        授权时间 {timestamp(g.authorizedAt)} · 截止 {timestamp(g.expiresAt)}
      </p>
      {g.revocationEventId && (
        <p>
          {jump(byId(g.revocationEventId), "撤销记录")} ·{" "}
          {timestamp(g.revokedAt!)} ·{" "}
          {evidenceText(g.revocationAction ?? undefined)}
        </p>
      )}
      {next && (
        <p>
          {jump(next, "后续授权 v" + next.authorizationVersion)} ·{" "}
          {timestamp(next.at)}
        </p>
      )}
      {latest && !latest.authorizationEventId && (
        <div>
          <p className="muted">
            {declarationLabel(v, latest)}，现有授权依据不变。
          </p>
          <details>
            <summary>查看最新声明的建议范围</summary>
            <p>{byId(latest.userRequestEventId).originalRequest}</p>
            <p>
              声明计划 · {latest.declaration.plan.map(agentName).join("、")}
            </p>
            <Limits grant={latest.declaration.requestedGrant} agents={[]} />
          </details>
        </div>
      )}
      <details>
        <summary>授权范围与声明计划</summary>
        <Limits grant={auth.authorization!.grant} agents={[]} />
        <p>
          声明主体 · {agentName(byId(declaration.eventId).agentId)} ·{" "}
          {declaration.declaration.goal}
        </p>
        <p>计划 · {g.plan.map(agentName).join("、") || "未列出"}</p>
        <p>实际调用 · {g.called.map(agentName).join("、") || "暂无"}</p>
        <p>
          未调用 · {g.missingAgents.map(agentName).join("、") || "无"}　计划外 ·{" "}
          {g.extraAgents.map(agentName).join("、") || "无"}
        </p>
        <p>
          未引用结果{" "}
          {g.unused.map((id) => "#" + byId(id).eventNo).join("、") || "无"}
          　未解决登记{" "}
          {g.gaps.map((id) => "#" + byId(id).eventNo).join("、") || "无"}
        </p>
        <p>
          授权编号 <code>{g.authorizationId}</code>
        </p>
        <p>
          声明摘要 <code>{g.declarationDigest}</code>
        </p>
        <p>
          冻结契约清单摘要 <code>{g.catalogDigest}</code>
        </p>
      </details>
      <details className="grant-timeline">
        <summary>
          授权历史 · {v.declarations.length} 份声明，
          {v.authorizationHistory.length} 版授权
        </summary>
        <ol>
          {v.events
            .filter((e) =>
              [
                "ROOT",
                "REQUEST",
                "DECLARE",
                "AUTHORIZE",
                "RECONFIRM",
                "EXEC_REQ",
                "VERDICT",
                "EXEC_RESULT",
                "REVOKE",
                "CONFLICT",
              ].includes(e.eventType),
            )
            .map((e) => {
              const related =
                e.id === g.userRequestEventId ||
                e.effectiveAuthorizationVersion === g.authorizationVersion;
              return (
                <li key={e.id} className={related ? "in-version" : ""}>
                  <div>{jump(e, fact(v, e))}</div>
                  <small>
                    {related ? "本版 · " : ""}
                    {timestamp(e.at)} {e.originalRequest}
                  </small>
                </li>
              );
            })}
        </ol>
      </details>
    </>
  );
}

export function GrantHeading({ grant: g }: { grant: GrantHistory }) {
  return (
    <strong>
      {title(g)} · {status(g)}
    </strong>
  );
}
