import { Button } from "@heroui/react";
import { CheckCircle2, ShieldCheck, XCircle } from "lucide-react";
import type { Graph, Review, Event } from "../../lib/model";
const fieldNames: Record<string, string> = {
  currency: "币种",
  maximumBudget: "最高预算",
  merchantId: "商户",
  productId: "商品",
  quantity: "数量",
  orderId: "订单号",
  attendees: "参会人",
  durationMinutes: "时长",
  start: "开始",
  end: "结束",
};
export function Inspector({
  graph,
  field,
  trace,
  review,
  event,
  select,
}: {
  graph: Graph;
  field?: string;
  trace: (field: string) => void;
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
  const path = field && r?.parameterPaths[field];
  const hops =
    path && field
      ? path.map((id) =>
          r?.parameterLineage.find(
            (h) => h.eventId === id && h.field === field,
          ),
        )
      : [];
  const total = hops.find(
    (h) => h?.transformation === "PRICE_PLUS_SHIPPING_MINUS_DISCOUNT",
  );
  const locked = r?.executionTimeline.find(
    (e) =>
      e.eventType === "EXEC_RESULT" &&
      e.action === "CREATE_ORDER" &&
      e.authorizationVersion === r.current?.authorizationVersion,
  );
  const resultLabel: Record<string, string> = {
    UNKNOWN: "无法核验",
    COMMITTED: "已执行",
    BLOCKED: "已拦截",
    PROPOSED: "仅提出申请",
    WAITING_APPROVAL: "待人工确认",
  };
  return (
    <aside className="inspector" id="evidence" tabIndex={-1}>
      <h2>
        <ShieldCheck />
        证据检查器
      </h2>
      <div className="tip">
        {!r
          ? "最新任务日志 · 尚未核验"
          : r.reconstructionStatus === "INVALID"
            ? "前缀核验失败 · 关系仅供排查"
            : "历史前缀 · 截至 #" + r.current.eventNo + " " + r.current.agentId}
        {r?.current?.schemaVersion === 1 && (
          <p>旧版证据只读，输入仅保留调用者。</p>
        )}
      </div>
      {!review && (
        <p className="tip">
          {graph.events.some((e) => e.eventType === "EXEC_REQ")
            ? "点击「重建调用链」，核对历史签名、报价来源与授权状态。"
            : "无关键申请，点击节点查看原始输入、返回或失败。"}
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
            {a.findings
              .filter((f) => !f.code.startsWith("MISSING_") || !!f.eventId)
              .map((finding, i) => {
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
                        {node.id === a.firstDeviation ? "首次偏移" : "相关事件"}{" "}
                        #{node.eventNo} · {finding.code}
                      </button>
                    ) : (
                      finding.code
                    )}
                    {source ? (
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
            <details>
              <summary>原始请求、确认授权与参与者</summary>
              <p>{r.root?.output.request}</p>
              <p>{r.participants.join(" · ")}</p>
              {r.authorization && (
                <button
                  className="link"
                  onClick={() => select(r.authorization!.id)}
                >
                  授权 #{r.authorization.eventNo} ·{" "}
                  {r.authorization.output.actions} · 有效至{" "}
                  {r.authorization.output.expires}
                </button>
              )}
              <p>前缀摘要 {r.evidenceSnapshot}</p>
              <p>申请摘要 {r.requestHash}</p>
            </details>
            <p>
              后续执行核对 · {resultLabel[review.execution.status]}{" "}
              {review.execution.resource}
            </p>
            {!review.execution.fullHistoryVerified && (
              <p className="bad">完整任务未通过核验</p>
            )}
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
            <p>
              因果节点 {r.causalNodes.length}　旁支 {r.sideBranches.length}
            </p>
          </section>
        </>
      )}
      {r?.current && Object.keys(r.parameterPaths).length > 0 && (
        <section className="paths">
          <h3>申请参数来源</h3>
          <div className="flex gap-2 flex-wrap">
            {Object.keys(r.parameterPaths).map((name) => (
              <Button
                key={name}
                size="sm"
                variant={field === name ? "primary" : "outline"}
                onPress={() => trace(name)}
              >
                {name === "amountMinor"
                  ? "金额 ¥" + Number(r.current.output.amountMinor) / 100
                  : name === "payee"
                    ? "收款方 " + r.current.output.payee
                    : (fieldNames[name] ?? name)}
              </Button>
            ))}
          </div>
          {path && (
            <div className="path-list">
              {total && (
                <p>
                  原价 {Number(total.sources[0].value) / 100} + 运费{" "}
                  {Number(total.sources[1].value) / 100} − 优惠{" "}
                  {Number(total.sources[2].value) / 100} ={" "}
                  {Number(total.value) / 100} 元
                </p>
              )}
              {locked && (
                <button className="link" onClick={() => select(locked.id)}>
                  锁定订单 {locked.output.orderId} · 收款方{" "}
                  {locked.output.payee}
                </button>
              )}
              {path.map((id, i) => {
                const node = byId.get(id)!;
                const hop = hops[i];
                return (
                  <button key={id} className="link" onClick={() => select(id)}>
                    #{node.eventNo} {node.agentId} · {node.sourceType}
                    <small>
                      {hop
                        ? hop.sources
                            .map((s) => s.field + " " + s.value)
                            .join(" / ") +
                          " → " +
                          hop.value +
                          " · " +
                          hop.transformation +
                          " · " +
                          hop.verification
                        : (node.output[field!] ?? node.output.merchantId)}
                    </small>
                  </button>
                );
              })}
            </div>
          )}
        </section>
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
              {event.id === r?.currentEventId &&
              r?.parameterPaths.amountMinor ? (
                <Button
                  size="sm"
                  variant="ghost"
                  onPress={() => trace("amountMinor")}
                >
                  ¥{(Number(event.output.amountMinor) / 100).toFixed(2)}
                </Button>
              ) : (
                <b>¥{(Number(event.output.amountMinor) / 100).toFixed(2)}</b>
              )}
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
                "schemaVersion",
                "parentEventId",
                "authorizationId",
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
