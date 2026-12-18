import { Button } from "@heroui/react";
import type { Event, Review } from "../../lib/model";
import { fieldNames } from "./fieldNames";

export function ParameterPaths({
  report: r,
  field,
  byId,
  selected,
  select,
  trace,
}: {
  report: Review["report"];
  field?: string;
  byId: ReadonlyMap<string, Event>;
  selected?: string;
  select: (id: string) => void;
  trace: (field: string) => void;
}) {
  const path = field && r.parameterPaths[field];
  const hops = field ? fieldLineage(r, field) : [];
  const steps = new Map<string, string[]>();
  const operands = new Map<string, Set<string>>();
  for (const hop of hops) {
    const inputs = hop.sources.map((source) => {
      const text = source.field + " " + (source.value ?? "未知");
      if (!operands.has(source.eventId))
        operands.set(source.eventId, new Set());
      operands.get(source.eventId)!.add(text);
      return text;
    });
    if (!steps.has(hop.eventId)) steps.set(hop.eventId, []);
    steps
      .get(hop.eventId)!
      .push(
        inputs.join(" / ") +
          " → " +
          hop.field +
          " " +
          (hop.value ?? "未知") +
          " · " +
          hop.transformation +
          " · " +
          hop.verification,
      );
  }
  const total = hops.find(
    (h) => h.transformation === "PRICE_PLUS_SHIPPING_MINUS_DISCOUNT",
  );
  const locked = r.executionTimeline.find(
    (e) =>
      e.eventType === "EXEC_RESULT" &&
      e.action === "CREATE_ORDER" &&
      e.authorizationVersion === r.current?.authorizationVersion,
  );
  return (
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
              锁定订单 {locked.output.orderId} · 收款方 {locked.output.payee}
            </button>
          )}
          {path.map((id) => {
            const node = byId.get(id);
            if (!node)
              return (
                <p key={id} className="bad">
                  来源事件缺失 · {id}
                </p>
              );
            return (
              <button
                key={id}
                aria-current={selected === id ? "step" : undefined}
                className="link"
                onClick={() => select(id)}
              >
                #{node.eventNo} {node.agentId} · {node.sourceType}
                <small>
                  {steps.get(id)?.join(" ｜ ") ??
                    [...(operands.get(id) ?? [])].join(" / ")}
                </small>
              </button>
            );
          })}
        </div>
      )}
    </section>
  );
}

function fieldLineage(report: Review["report"], field: string) {
  const { parameterLineage, currentEventId } = report;
  const index = new Map(
    parameterLineage.map((h) => [h.eventId + ":" + h.field, h]),
  );
  const keys = new Set([currentEventId + ":" + field]);
  for (const key of keys) {
    for (const source of index.get(key)?.sources ?? [])
      keys.add(source.eventId + ":" + source.field);
  }
  return parameterLineage.filter((h) => keys.has(h.eventId + ":" + h.field));
}
