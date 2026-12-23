import type { Event, Graph } from "../../lib/model";

const kinds: Record<string, string> = {
  DATA: "数据",
  DECISION: "决策输入",
  INVOCATION: "调用",
  AUTHORIZATION: "授权",
};

/** A platform statement can be prompted by a signed request without being that signer's claim. */
function signedBy({ input, sourceType }: Event) {
  if (!input.signer) return "平台签名";
  return sourceType === "TRUSTED_PLATFORM"
    ? `平台签名，由 ${input.signer} 的签名请求触发`
    : `${input.signer} 签名上报，平台入链时再签`;
}

export function EventRecord({ event, graph }: { event: Event; graph: Graph }) {
  const numbers = new Map(graph.events.map((e) => [e.id, e.eventNo]));
  const upstream = graph.dependencies
    .filter((d) => d.eventId === event.id)
    .map((d) => `#${numbers.get(d.upstreamId)} ${kinds[d.kind] ?? d.kind}`);
  const rows = [
    ["事件", `#${event.eventNo} ${event.eventType} · ${event.action}`],
    ["执行者", event.agentId],
    ["谁签的", signedBy(event)],
    ["来源标记", event.sourceType],
    ["上游", upstream.join("，") || "无，这是第一个事件"],
    ["eventHash", event.eventHash],
    ["平台签名", event.signature.slice(0, 44) + "…"],
  ];
  return (
    <dl className="record">
      {rows.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}
