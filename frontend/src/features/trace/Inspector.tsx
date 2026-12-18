import { Button } from "@heroui/react";
import { CheckCircle2, ShieldCheck, XCircle } from "lucide-react";
import type { Graph, Review, Event } from "../../lib/model";
const fieldNames: Record<string, string> = {
  amountMinor: "金额",
  payee: "收款方",
  busy: "忙碌时段",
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
  const index = new Map(
    r?.parameterLineage.map((h) => [h.eventId + ":" + h.field, h]),
  );
  const keys = new Set(field && r ? [r.currentEventId + ":" + field] : []);
  for (const key of keys) {
    for (const source of index.get(key)?.sources ?? [])
      keys.add(source.eventId + ":" + source.field);
  }
  const hops =
    r?.parameterLineage.filter((h) => keys.has(h.eventId + ":" + h.field)) ??
    [];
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
    NOT_REQUESTED: "未提出执行申请",
    UNKNOWN: "无法核验",
    COMMITTED: "已执行",
    BLOCKED: "已拦截",
    PROPOSED: "仅提出申请",
    WAITING_APPROVAL: "待人工确认",
  };
  return (
    <aside className="inspector" id="evidence" tabIndex={-1}>
      <div className="inspector-top">
        <h2>
          <ShieldCheck />
          证据检查器
        </h2>
        <nav aria-label="证据导航">
          {r && <a href="#verdict">核验结果</a>}
          {r && Object.keys(r.parameterPaths).length > 0 && (
            <a href="#parameter-paths">参数来源</a>
          )}
          {event && <a href="#event-detail">事件详情</a>}
        </nav>
      </div>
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
          {graph.events.some(
            (e) => e.eventType === "EXEC_REQ" || e.eventType === "FAILURE",
          )
            ? "点击「重建调用链」，核对历史签名、数据来源与授权状态。"
            : "无关键申请，点击节点查看原始输入、返回或失败。"}
        </p>
      )}
      {review && r && (
        <>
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
            {(
              a?.findings ??
              r.anomalies.filter(
                (f) => f.expected || f.code !== r.current.output.error,
              )
            )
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
                        {node.id === a?.firstDeviation
                          ? "首次偏移"
                          : "相关事件"}{" "}
                        #{node.eventNo} · {finding.code}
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
              {r.authorization && (
                <pre>{JSON.stringify(r.authorization.output, null, 2)}</pre>
              )}
              {r.requestHash && <p>申请摘要 {r.requestHash}</p>}
            </details>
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
                {f.affectedFields
                  .map((name) => fieldNames[name] ?? name)
                  .join("、")}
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
          </section>
        </>
      )}
      {r?.current && Object.keys(r.parameterPaths).length > 0 && (
        <section id="parameter-paths" className="paths">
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
              {total &&
                total.sources.length === 3 &&
                total.verification === "VERIFIED" && (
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
              {path.map((id) => {
                const node = byId.get(id)!;
                const steps = hops.filter((h) => h.eventId === id);
                const operands = hops
                  .flatMap((h) => h.sources.filter((s) => s.eventId === id))
                  .map((s) => s.field + " " + (s.value ?? "未知"));
                return (
                  <button
                    key={id}
                    aria-current={event?.id === id ? "step" : undefined}
                    className="link"
                    onClick={() => select(id)}
                  >
                    #{node.eventNo} {node.agentId} · {node.sourceType}
                    <small>
                      {steps.length
                        ? steps
                            .map(
                              (h) =>
                                h.sources
                                  .map(
                                    (s) => s.field + " " + (s.value ?? "未知"),
                                  )
                                  .join(" / ") +
                                " → " +
                                h.field +
                                " " +
                                (h.value ?? "未知") +
                                " · " +
                                h.transformation +
                                " · " +
                                h.verification,
                            )
                            .join(" ｜ ")
                        : [...new Set(operands)].join(" / ")}
                    </small>
                  </button>
                );
              })}
            </div>
          )}
        </section>
      )}
      {event && (
        <section id="event-detail" className="event-detail" key={event.id}>
          <h3>
            #{event.eventNo}　{event.agentId}
          </h3>
          {event.output.busy !== undefined && (
            <div className="amount">
              {event.output.attendee} · {event.output.busy || "全天空闲"}
            </div>
          )}
          {event.output.start && event.output.end && (
            <div className="amount">
              {event.output.start} ～ {event.output.end}　
              {event.output.durationMinutes} 分钟
            </div>
          )}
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
