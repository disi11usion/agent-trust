import { ClipboardCheck, FileSearch, GitFork, ScanEye } from "lucide-react";
import type { Evidence, EventReport } from "../../../shared/src/model";
import {
  agentName,
  callState,
  fieldName,
  reasonText,
} from "../../../shared/src/words";
import { timestamp } from "./ExecutionBasis";

const labels: Record<string, string> = {
  max: "最多",
  min: "至少",
  equals: "等于",
  in: "限于",
  VERSION: "授权版本",
  ACTIVE: "授权有效性",
  RUN: "运行凭证",
  CONFLICT_RULE: "执行冲突",
  BINDING: "申请绑定",
  ACTION: "授权动作",
  DRIFT: "参数偏移",
  UPSTREAM: "上游声明",
  DELEGATION: "委派范围",
  LIMIT: "单次限制",
  CAP: "执行名额",
  FIELDS: "字段来源",
  TRANSFERS: "必要转交",
  INPUT_PROOF: "输入证明",
  RECEIPTS: "未收回执",
  CALLS: "未决调用",
  CONFIRM: "再次确认",
  VERIFIED: "全部适用检查通过",
  MATCH: "一致",
  MISMATCH: "不一致",
  LEGACY_UNBOUND: "历史规则未绑定",
  POLICY_UNAVAILABLE: "规则不可用",
  ENGINE_UNSUPPORTED: "不支持此引擎",
  INSUFFICIENT_EVIDENCE: "证据不足",
  COMPLETE: "完整",
  INCOMPLETE: "有缺口",
  NOT_APPLICABLE: "不适用",
  SUPERSEDED: "已有新授权，未重评",
  EXEMPT_RETRY: "重试已解释",
  OBSERVED: "已记录",
  BLOCKING: "阻塞申请",
  FULL: "完整覆盖",
  PARTIAL: "部分覆盖",
  OUT_OF_SCOPE: "覆盖范围外",
  UNAVAILABLE: "观察者不可用",
  NOT_DEPLOYED: "未配置观察者",
  UNREPORTED: "尚未收到观察记录",
  UNKNOWN: "未知",
  EXCLUDED: "完整记录中缺失",
  CONFLICT: "内容不同",
  CONFLICTING: "证据冲突",
  CORROBORATED: "多方佐证",
  INDEPENDENTLY_OBSERVED: "独立观察",
  COUNTERPART_CONFIRMED: "接收方确认",
  SELF_DECLARED: "仅提供方声明",
};
const label = (key: string) => labels[key] ?? key;
const rules = (ids: string[]) =>
  ids.map((k) => label(k === "CONFLICT" ? "CONFLICT_RULE" : k)).join("、");
const yes = (value: boolean | null) =>
  value === null ? "未知" : value ? "是" : "否";

export function ProofDetails({
  view,
  event,
  call,
  pick,
}: {
  view: EventReport;
  event: Evidence;
  call?: Evidence;
  pick: (id: string) => void;
}) {
  const report =
    event.id === view.currentEventId ? view.completeness : undefined;
  const eligibility = report?.executionEligibility;
  const byId = (id?: string | null) => view.events.find((row) => row.id === id);
  const jump = (id?: string | null) => {
    const e = byId(id);
    return (
      e && (
        <button className="jump" key={id} onClick={() => pick(e.id)}>
          #{e.eventNo}
        </button>
      )
    );
  };
  const decision =
    event.decision ??
    byId(event.executionBinding?.verdictEventId ?? event.latestVerdictEventId)
      ?.decision;
  const checks = decision?.context?.checks;
  const chain = event.delegation
    ? [event.id]
    : (report?.delegationEventIds ?? []);
  const inputs = call?.inputEvidence;
  return (
    <>
      {report && eligibility && (
        <details className="fact-fold">
          <summary>
            <ClipboardCheck aria-hidden />
            完整性与执行资格
          </summary>
          <p>
            主路径 · {label(report.path.status)}　授权范围 ·{" "}
            {label(report.authorizationScope.status)}
          </p>
          {report.path.issues.map((gap, i) => (
            <p key={i}>
              {jump(gap.eventId)}{" "}
              {gap.reason === "INPUT_PROOF"
                ? "缺少契约要求的输入证明"
                : (gap.field ?? callState(gap.reason).label)}
            </p>
          ))}
          {report.authorizationScope.issues.map((x) => (
            <p key={x.eventId + x.reason}>
              {jump(x.eventId)} {agentName(x.callee)} ·{" "}
              {x.onCausalPath ? "主路径" : "旁支"} · {callState(x.reason).label}{" "}
              · {label(x.disposition)}
            </p>
          ))}
          <p>
            执行资格 ·{" "}
            {eligibility.reasonCode
              ? reasonText(eligibility.reasonCode)
              : label(eligibility.source)}
          </p>
          {eligibility.evaluationTime != null && (
            <small>只读评估于 {timestamp(eligibility.evaluationTime)}</small>
          )}
          {!!eligibility.blockingEvidenceRefs.length && (
            <p>阻塞证据 {eligibility.blockingEvidenceRefs.map(jump)}</p>
          )}
        </details>
      )}
      {!!chain.length && (
        <details className="fact-fold">
          <summary>
            <GitFork aria-hidden />
            委派链 · {chain.length} 级
          </summary>
          {chain.map((id) => {
            const d = byId(id)?.delegation;
            return (
              d && (
                <div key={id}>
                  <p>
                    {jump(id)} {agentName(d.delegator)} →{" "}
                    {agentName(d.delegatee)} · 上级 {jump(d.parentEventId)}
                  </p>
                  <small>
                    {timestamp(d.issuedAt)} 至 {timestamp(d.expiresAt)}
                  </small>
                  <p>可调用 {d.resources.join("、")}</p>
                  <p>
                    剩余 {d.remainingDepth} 级 ·{" "}
                    {d.canRedelegate ? "允许" : "禁止"}继续委派
                  </p>
                  {d.grant.actions.map((action) => (
                    <p key={action}>
                      {action} · 上限 {d.grant.maxExecutions[action] ?? 1} 次{" "}
                      {d.grant.reconfirm.includes(action) && "· 需再次确认"}
                    </p>
                  ))}
                  {Object.entries(d.grant.limits).map(([field, limits]) => (
                    <p key={field}>
                      {fieldName(field)} ·{" "}
                      {Object.entries(limits)
                        .map(([op, value]) => label(op) + " " + String(value))
                        .join("，")}
                    </p>
                  ))}
                </div>
              )
            );
          })}
        </details>
      )}
      {inputs && (
        <details className="fact-fold">
          <summary>
            <ScanEye aria-hidden />
            输入证据 · {inputs.inputs.length} 项
          </summary>
          <p>
            登记 {jump(call?.id)} · 结果 {jump(inputs.resultEventId) ?? "未知"}
          </p>
          <p>
            签收 {jump(inputs.receipt.eventId)} {inputs.receipt.signer} ·{" "}
            {label(inputs.receipt.coverage)}
          </p>
          <p>
            运行时 {jump(inputs.context.eventId)} {inputs.context.signer} ·{" "}
            {label(inputs.context.coverage)}
          </p>
          {inputs.inputs.map((x) => (
            <div key={x.sourceEventId}>
              <p className={x.visibility === "CONFLICTING" ? "bad" : ""}>
                {jump(x.sourceEventId)} 已提供 · {label(x.visibility)}
              </p>
              <p>
                收到 · {label(x.received)}　观察 · {label(x.observed)}
              </p>
              <p>
                声明使用 · {yes(x.declaredUsed)}　选中 · {yes(x.selected)}
              </p>
              {x.fields.map((f) => (
                <p key={f.field}>
                  {fieldName(f.field)} · 签收{label(f.received)}，观察
                  {label(f.observed)}
                </p>
              ))}
            </div>
          ))}
          <small>观察仅证明输入经过该边界，无法确认它如何影响推理。</small>
        </details>
      )}
      {decision && (
        <details className="fact-fold">
          <summary>
            <FileSearch aria-hidden />
            判定依据 · 回放{label(decision.status)}
          </summary>
          <p>历史签名 · {reasonText(decision.historicalVerdict.reasonCode)}</p>
          {decision.historicalReplay && (
            <p>
              历史重算 ·{" "}
              {reasonText(decision.historicalReplay.outcome.reasonCode)}
            </p>
          )}
          {decision.currentPolicyOnHistoricalInputs && (
            <p>
              固定历史输入，按当前规则 ·{" "}
              {reasonText(
                decision.currentPolicyOnHistoricalInputs.outcome.reasonCode,
              )}
            </p>
          )}
          {decision.context && checks && (
            <>
              <p>
                规则 {decision.context.policy.policyVersion} · 引擎{" "}
                {decision.context.policy.engineVersion}
              </p>
              <code className="digest">{decision.context.policyDigest}</code>
              <p>命中 {rules(checks.matchedRuleIds)}</p>
              <p>已检查 {rules(checks.checkedRuleIds)}</p>
              <p>未检查 {rules(checks.skippedRuleIds) || "无"}</p>
              <p>当时的证据 {checks.evidenceRefs.map(jump)}</p>
            </>
          )}
        </details>
      )}
    </>
  );
}
