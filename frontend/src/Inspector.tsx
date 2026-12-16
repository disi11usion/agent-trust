import { CheckCircle2, ShieldCheck, XCircle } from "lucide-react";
import type { Graph, Review, Event } from "./model";
export function Inspector({
  graph,
  children,
  review,
  event,
  select,
}: {
  graph: Graph;
  children: React.ReactNode;
  review?: Review;
  event?: Event;
  select: (id: string) => void;
}) {
  const byId = new Map(graph.events.map((e) => [e.id, e]));
  const r = review?.report;
  const a = review?.historicalAssessment;
  const links = graph.dependencies.filter(
    (e) => e.eventId === event?.id || e.upstreamId === event?.id,
  );
  const lines =
    r?.parameterLineage.filter((l) => l.eventId === event?.id) ?? [];
  return (
    <aside className="inspector" id="evidence" tabIndex={-1}>
      <h2>
        <ShieldCheck />
        证据检查器
      </h2>
      {children}
      {!review && (
        <p className="tip">
          {graph.events.some((e) => e.eventType === "EXEC_REQ")
            ? "点击「重建调用链」，核对历史签名、报价来源与授权状态。"
            : "仅查询任务已完成，点击节点查看报价和比价结果。"}
        </p>
      )}
      {review && r && a && (
        <>
          <section className="decision" aria-live="polite">
            <div className="flex items-center justify-between">
              <b>历史决策</b>
              <strong
                className={
                  review.recordedDecisionStatus !== "VERIFIED" ||
                  review.recordedDecision?.decision === "REQUIRE_APPROVAL"
                    ? "neutral"
                    : review.recordedDecision?.decision === "DENY"
                      ? "bad"
                      : "good"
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
            {a.reasonCode.startsWith("MISSING_QUOTE") && (
              <p>尚未取得所有必要报价。</p>
            )}
            <p>
              快照重验　{a.decision} · {r.reconstructionStatus}
            </p>
            {review.recordedDecisionStatus === "VERIFIED" &&
              review.recordedDecision?.reasonCode === "REVOKED" && (
                <p>授权已撤销。申请时的快照仍可核验，网关已阻止付款。</p>
              )}
            <p>
              授权 v{r.current?.authorizationVersion ?? "—"} 当前状态　
              {review.authorizationActiveNow ? "有效" : "已失效或无法验证"}
            </p>
            {a.findings.map((finding, i) => {
              const node = finding.eventId
                ? byId.get(finding.eventId)
                : undefined;
              const source = finding.expected
                ? byId.get(finding.expected)
                : undefined;
              return (
                <div key={i} className="finding">
                  {node ? (
                    <button onClick={() => select(node.id)}>
                      {node.id === a.firstDeviation ? "首次偏移" : "相关事件"} #
                      {node.eventNo} · {finding.code}
                    </button>
                  ) : (
                    finding.code
                  )}
                  {source ? (
                    <button onClick={() => select(source.id)}>
                      遗漏的报价 #{source.eventNo} · {source.agentId}
                    </button>
                  ) : (
                    finding.expected && (
                      <div>
                        预期 {finding.expected}
                        {finding.actual && " → 实际 " + finding.actual}
                      </div>
                    )
                  )}
                </div>
              );
            })}
            <div className="checks">
              {Object.entries({
                平台签名: r.integrity.signatureValid,
                "Hash DAG": r.integrity.hashDagValid,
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
            {[...r.missingEvidence, ...r.integrity.unverifiedSegments].map(
              (v) => (
                <p key={v} className="bad">
                  {v}
                </p>
              ),
            )}
            <p>
              因果节点 {r.causalNodes.length}　旁支 {r.sideBranches.length}
            </p>
          </section>
        </>
      )}
      {event && (
        <section className="event-detail" key={event.id}>
          <h3>
            #{event.eventNo}　{event.agentId}
          </h3>
          <p>
            {event.eventType} · {event.action} · {event.status}
          </p>
          <p>
            {event.sourceType}　授权 v{event.authorizationVersion ?? "—"}
          </p>
          <p>{event.occurredAt}</p>
          {event.output.amountMinor && (
            <div className="amount">
              <span>
                商户 {event.output.merchantId} · {event.output.currency}
              </span>
              <b>¥{(Number(event.output.amountMinor) / 100).toFixed(2)}</b>
            </div>
          )}
          <details>
            <summary>输入 / 输出</summary>
            <pre>
              {JSON.stringify(
                { input: event.input, output: event.output },
                null,
                2,
              )}
            </pre>
          </details>
          {lines.length > 0 && (
            <>
              <h4>参数血缘</h4>
              {lines.map((l) => (
                <div className="lineage" key={l.field}>
                  <b>
                    {l.field} = {l.value}
                  </b>
                  <p className={l.verification === "VERIFIED" ? "good" : "bad"}>
                    {l.transformation} · {l.verification}
                  </p>
                  {l.sources.map((s) => (
                    <button
                      key={s.eventId + s.field}
                      onClick={() => select(s.eventId)}
                    >
                      ↖ #{byId.get(s.eventId)?.eventNo} {s.field} = {s.value} ·{" "}
                      {s.sourceType}
                    </button>
                  ))}
                </div>
              ))}
            </>
          )}
          <h4>上下游依赖 · {links.length}</h4>
          {links.map((l) => {
            const up = l.eventId === event.id;
            const other = byId.get(up ? l.upstreamId : l.eventId);
            return (
              other && (
                <button
                  className="link"
                  key={l.kind + other.id + l.eventId}
                  onClick={() => select(other.id)}
                >
                  {up ? "↑" : "↓"} #{other.eventNo} {other.agentId} · {l.kind}
                  <small>{other.eventHash}</small>
                </button>
              )
            );
          })}
          <details>
            <summary>摘要与签名</summary>
            {(
              [
                "id",
                "attemptId",
                "delegationId",
                "eventHash",
                "historyHash",
                "keyId",
                "signature",
              ] as const
            ).map((k) => (
              <div key={k}>
                <b>{k}</b>
                <pre>{event[k]}</pre>
              </div>
            ))}
          </details>
        </section>
      )}
    </aside>
  );
}
