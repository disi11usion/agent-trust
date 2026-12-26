import type { EventReport, Evidence } from "../../../shared/src/model";
import { agentName, reasons } from "../../../shared/src/words";

export function timestamp(ms: number) {
  const date = new Date(ms);
  return (
    <time dateTime={date.toISOString()}>
      {date.toLocaleString("zh-CN", { hour12: false })}.
      {String(date.getMilliseconds()).padStart(3, "0")}
    </time>
  );
}

/** Show the server's verified references in either direction, never infer a match by time or status. */
export function ExecutionBasis({
  view,
  event,
  pick,
}: {
  view: EventReport;
  event: Evidence;
  pick: (id: string) => void;
}) {
  if (!["EXEC_REQ", "EXEC_RESULT", "VERDICT"].includes(event.eventType))
    return null;
  const { events } = view;
  const byId = (id?: string | null) => events.find((e) => e.id === id);
  const request =
    event.eventType === "EXEC_REQ"
      ? event
      : byId(
          event.executionBinding?.requestEventId ??
            event.conclusion?.requestEventId,
        );
  if (!request) return <p className="bad">缺少执行申请关联。</p>;
  const actual = byId(request.application?.receiptEventId);
  const verdict = event.conclusion
    ? event
    : byId(actual?.executionBinding?.verdictEventId);
  const receipt =
    actual && actual.executionBinding?.verdictEventId === verdict?.id
      ? actual
      : undefined;
  const c = verdict?.conclusion;
  const latest = byId(request.latestVerdictEventId);
  const proposal = view.proposals.find((p) => p.id === request.id);
  const conflict = view.backwardTrace.relations.find(
    (r) => r.kind === "CONFLICT" && r.source === request.id,
  );
  const jump = (e: Evidence, text: string) => (
    <button className="jump" onClick={() => pick(e.id)}>
      {text} #{e.eventNo}
    </button>
  );
  const other = events.filter(
    (e) => e.conclusion?.requestEventId === request.id && e !== verdict,
  );
  return (
    <div className="binding">
      {event === request && proposal && (
        <p>
          {proposal.assessmentSource === "SIGNED_QUERY"
            ? "申请评估（最近签名查询）"
            : "当前申请评估（只读推导）"}{" "}
          ·{" "}
          {reasons[proposal.assessment.reasonCode] ??
            proposal.assessment.reasonCode}
        </p>
      )}

      {receipt && verdict && c ? (
        <>
          <p>
            <b className="good">执行依据已核验</b> ·{" "}
            {agentName(receipt.agentId)}的回执 #{receipt.eventNo}{" "}
            引用了平台签发的可信结论 #{verdict.eventNo}。
          </p>

          <p>执行方报告的执行时间在结论有效期内。</p>
        </>
      ) : event.conclusion ? (
        <p>目前未收到引用该结论的执行回执。</p>
      ) : (
        <p>目前未收到该申请的执行回执。</p>
      )}
      <div className="basis-links">
        {event !== request && jump(request, "查看申请")}
        {receipt &&
          verdict &&
          event !== verdict &&
          jump(verdict, "查看签名结论")}
        {receipt && event !== receipt && jump(receipt, "查看引用回执")}
      </div>
      {verdict && c && (
        <>
          <details>
            <summary>签发与执行时间</summary>
            <dl className="record">
              <div>
                <dt>签发时间</dt>
                <dd>{timestamp(c.issuedAt)}</dd>
              </div>
              <div>
                <dt>有效截止</dt>
                <dd>{timestamp(c.expiresAt)}</dd>
              </div>
              {receipt?.executedAt != null && (
                <>
                  <div>
                    <dt>报告执行</dt>
                    <dd>{timestamp(receipt.executedAt)}</dd>
                  </div>
                  <div>
                    <dt>平台收件</dt>
                    <dd>{timestamp(receipt.at)}</dd>
                  </div>
                </>
              )}
            </dl>
          </details>
          <details>
            <summary>结论摘要与标识</summary>
            <p>签名信封 SHA-256</p>
            <code className="digest">{c.conclusionDigest}</code>
            <dl className="record">
              <div>
                <dt>结论编号</dt>
                <dd>{c.conclusionId}</dd>
              </div>
              <div>
                <dt>查询随机数</dt>
                <dd>{c.nonce}</dd>
              </div>
              <div>
                <dt>执行尝试</dt>
                <dd>{verdict.attemptId}</dd>
              </div>
              {receipt?.content?.executionId && (
                <div>
                  <dt>执行编号</dt>
                  <dd>{receipt.content.executionId}</dd>
                </div>
              )}
            </dl>
          </details>
        </>
      )}
      {!latest && <p>未找到已签发的执行结论。</p>}
      {receipt?.afterRevocation && (
        <p className="bad">
          撤销后收到回执。收件顺序无法证明执行发生在撤销之后。
        </p>
      )}
      {event === request && request.application && (
        <details>
          <summary>
            申请摘要及执行尝试（
            {request.application.executionCallEventIds.length}）
          </summary>
          <code>{request.eventHash}</code>
          {request.application.executionCallEventIds.map((id) => (
            <p key={id}>
              {jump(byId(id)!, "执行登记")} · {byId(id)!.attemptId}
            </p>
          ))}
        </details>
      )}
      {latest && latest !== event && (
        <p>
          {jump(latest, "最新查询")} ·{" "}
          {reasons[latest.output.reasonCode] ?? latest.output.reasonCode}
        </p>
      )}
      {conflict && (
        <p className="bad">
          该申请存在回执冲突。{jump(byId(conflict.target)!, "查看冲突")}
        </p>
      )}
      {request.authorizationVersion === view.version && view.revoked && (
        <p className="bad">当前授权已撤销或过期。</p>
      )}
      {!!other.length && (
        <details>
          <summary>同一申请的其他查询（{other.length}）</summary>
          {other.map((e) => (
            <p key={e.id}>
              {jump(
                e,
                e.id === actual?.executionBinding?.verdictEventId
                  ? "回执已引用"
                  : "未见回执引用",
              )}{" "}
              · {reasons[e.output.reasonCode] ?? e.output.reasonCode}
            </p>
          ))}
        </details>
      )}
    </div>
  );
}
