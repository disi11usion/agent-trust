import { Button } from "@heroui/react";
import type { Graph, Review, Event } from "../../lib/model";

export function EventDetail({
  event,
  graph,
  report,
  byId,
  trace,
  select,
}: {
  event: Event;
  graph: Graph;
  report?: Review["report"];
  byId: ReadonlyMap<string, Event>;
  trace: (field: string) => void;
  select: (id: string) => void;
}) {
  const links = graph.dependencies.filter(
    (e) => e.eventId === event.id || e.upstreamId === event.id,
  );
  const lines =
    report?.parameterLineage.filter((l) => l.eventId === event.id) ?? [];
  return (
    <section id="event-detail" className="event-detail">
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
          {event.id === report?.currentEventId &&
          report?.parameterPaths.amountMinor ? (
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
  );
}
