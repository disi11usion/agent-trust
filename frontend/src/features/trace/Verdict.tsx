import { Button } from "@heroui/react";
import { CheckCircle2, XCircle } from "lucide-react";
import { Findings, Execution, type VerdictProps } from "./VerdictEvidence";
export function Verdict(props: VerdictProps) {
  const { review, select } = props;
  const { report: r, historicalAssessment: a } = review;
  return (
    <section id="verdict" className="decision" aria-live="polite">
      <p className={review.rules.status === "MATCH" ? "fact" : "bad"}>
        {review.rules.status === "MATCH"
          ? "规则版本一致 · " + review.rules.current
          : review.rules.status === "UNVERIFIED"
            ? "规则版本无法核实"
            : (review.rules.recorded
                ? "原规则 " + review.rules.recorded
                : "规则版本未记录") +
              " · 当前 " +
              review.rules.current +
              "。如需继续执行，请新建任务。"}
      </p>
      {a ? (
        <>
          <div className="flex items-center justify-between">
            <b>历史决策</b>
            <strong
              data-decision={
                review.recordedDecisionStatus === "VERIFIED"
                  ? review.recordedDecision?.decision
                  : undefined
              }
            >
              {review.recordedDecisionStatus === "UNVERIFIED"
                ? "无法核实"
                : (review.recordedDecision?.decision ?? "尚未执行")}
            </strong>
          </div>
          <p>
            {review.recordedDecisionStatus === "VERIFIED" &&
              review.recordedDecision?.reasonCode}
          </p>
          {review.decisionDetailsStatus !== "ABSENT" && (
            <p
              className={
                review.decisionDetailsStatus === "VERIFIED" ? "fact" : "bad"
              }
            >
              {
                {
                  VERIFIED: "裁决明细已核验",
                  UNSIGNED: "旧版明细未签名",
                  MISMATCH: "裁决明细与签名摘要不符",
                  UNVERIFIED: "裁决明细无法核实",
                }[review.decisionDetailsStatus]
              }
            </p>
          )}
          {review.recordedFindings.length > 0 && (
            <details>
              <summary>
                原裁决明细 · {review.recordedFindings.length} 项
              </summary>
              {review.recordedFindings.map((f, i) => (
                <p key={i}>
                  {f.code} · {f.agentId ?? "网关"}　预期 {f.expected ?? "—"}
                  ，实际 {f.actual ?? "—"}
                </p>
              ))}
            </details>
          )}
          <p className="fact">
            当前规则重算　{a.decision} · {r.reconstructionStatus}
          </p>
          {a.reasonCode === "APPROVED_PARAMETERS_CHANGED" && (
            <p>重验时的报价与确认内容不符。请新建任务核对最新报价。</p>
          )}
          {a.reasonCode === "NOT_AUTHORIZED" && <p>仅查询授权不允许下单。</p>}
          {a.decision === "REQUIRE_APPROVAL" && (
            <p>当前规则要求补充购买授权。</p>
          )}
          {a.reasonCode === "OMITTED_QUOTE" && (
            <p>比价时遗漏了已取得的报价。选择黄色旁支可查看原始价格。</p>
          )}
          {a.reasonCode === "NOT_LOWEST" && (
            <p>已选报价高于参与比价的最低总价，金额单位为分。</p>
          )}
          {a.reasonCode === "OMITTED_ATTENDEE" && (
            <p>
              排期时遗漏了已取得的日程。选择黄色旁支可查看该参会人的忙碌时段。
            </p>
          )}
          {a.reasonCode === "NOT_EARLIEST" && (
            <p>已选时段晚于所有参会人共同空闲的最早时段。</p>
          )}
          {a.reasonCode === "SLOT_CONFLICT" && (
            <p>已选时段与某位参会人的日程冲突。</p>
          )}
          {a.reasonCode.startsWith("MISSING_QUOTE") && (
            <p>尚未取得所有必要报价。</p>
          )}
          {review.recordedDecisionStatus === "VERIFIED" &&
            review.recordedDecision?.reasonCode === "REVOKED" && (
              <p>授权已撤销。申请时的快照仍可核验，网关已阻止付款。</p>
            )}
        </>
      ) : (
        <div>
          <b>失败追溯</b>
          {r.reconstructionStatus !== "INVALID" && (
            <Button
              variant="ghost"
              size="sm"
              onPress={() => select(r.currentEventId)}
            >
              #{r.current.eventNo} · {r.current.agentId}
            </Button>
          )}
          <p>
            {r.current.output.error} ·{" "}
            {r.current.output.error === "NO_COMMON_SLOT"
              ? "无共同空闲时段"
              : "工具调用失败"}
          </p>
        </div>
      )}
      <p className="fact">
        授权 v{r.current?.authorizationVersion ?? "—"} 当前状态　
        {review.authorizationActiveNow ? "有效" : "已失效或无法验证"}
      </p>
      <Findings {...props} />
      {a?.decision === "DENY" &&
        r.integrity.signatureValid &&
        r.integrity.hashDagValid &&
        r.integrity.historyValid &&
        r.integrity.structuralIntegrity && (
          <p className="bad">签名有效，业务核验未通过</p>
        )}
      <h3 className="check-title">完整性核验</h3>
      <div className="checks">
        {Object.entries({
          平台签名: r.integrity.signatureValid,
          依赖摘要: r.integrity.hashDagValid,
          历史摘要: r.integrity.historyValid,
          结构完整: r.integrity.structuralIntegrity,
          必要证据: r.businessCompleteness,
        }).map(([k, v]) => (
          <span key={k}>
            <span className="sr-only">{v ? "通过" : "未通过"}</span>
            {v ? (
              <CheckCircle2 className="good" />
            ) : (
              <XCircle className="bad" />
            )}
            {k}
          </span>
        ))}
      </div>
      {[...r.missingEvidence, ...r.integrity.unverifiedSegments].map((v) => (
        <p key={v} className="bad">
          {v}
        </p>
      ))}
      <details>
        <summary>原始请求、确认授权与参与者</summary>
        <p>{r.root?.output.request}</p>
        <p>{r.participants.join(" · ")}</p>
        {r.authorization && (
          <button className="link" onClick={() => select(r.authorization!.id)}>
            授权 #{r.authorization.eventNo} · {r.authorization.output.actions} ·
            有效至 {r.authorization.output.expires}
          </button>
        )}
        <p>
          {r.root?.schemaVersion === 3 ? "完整任务摘要" : "前缀摘要"}{" "}
          {r.evidenceSnapshot}
        </p>
        {r.authorization && (
          <pre>{JSON.stringify(r.authorization.output, null, 2)}</pre>
        )}
        {r.requestHash && <p>申请摘要 {r.requestHash}</p>}
      </details>
      <Execution {...props} />
    </section>
  );
}
