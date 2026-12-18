import { Button } from "@heroui/react";
import type { Event, Review } from "../../lib/model";
import { fieldNames } from "./fieldNames";
import { CheckCircle2, XCircle } from "lucide-react";
const resultLabel: Record<string, string> = {
  NOT_REQUESTED: "未提出执行申请",
  UNKNOWN: "无法核验",
  COMMITTED: "已执行",
  BLOCKED: "已拦截",
  PROPOSED: "仅提出申请",
  WAITING_APPROVAL: "待人工确认",
};

type VerdictProps = {
  review: Review;
  byId: ReadonlyMap<string, Event>;
  select: (id: string) => void;
};

function Findings({ review, byId, select }: VerdictProps) {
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
                    预期 {finding.expected}
                    {" → 实际 " + (finding.actual ?? "缺失")}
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

function Execution({ review, byId, select }: VerdictProps) {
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
        <summary>网关记录</summary>
        <p>裁决事件 {review.execution.verdictId ?? "—"}</p>
        <p>结果事件 {review.execution.resultId ?? "—"}</p>
      </details>
    </>
  );
}

export function Verdict(props: VerdictProps) {
  const { review, select } = props;
  const { report: r, historicalAssessment: a } = review;
  return (
    <section id="verdict" className="decision" aria-live="polite">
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
          {a.reasonCode === "APPROVED_PARAMETERS_CHANGED" && (
            <p>
              重验时的报价与确认内容不符，已阻止下单。请新建任务核对最新报价。
            </p>
          )}
          {a.reasonCode === "NOT_AUTHORIZED" && (
            <p>仅查询授权不允许下单，已阻止创建订单和付款。</p>
          )}
          {a.decision === "REQUIRE_APPROVAL" && (
            <p>本次申请缺少购买授权，尚未创建订单。</p>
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
          <p className="fact">
            快照重验　{a.decision} · {r.reconstructionStatus}
          </p>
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
        <p>前缀摘要 {r.evidenceSnapshot}</p>
        {r.authorization && (
          <pre>{JSON.stringify(r.authorization.output, null, 2)}</pre>
        )}
        {r.requestHash && <p>申请摘要 {r.requestHash}</p>}
      </details>
      <Execution {...props} />
    </section>
  );
}
