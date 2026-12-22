import { Button } from "@heroui/react";
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { ArrowUpRight } from "lucide-react";
import { api } from "../../lib/api";
import type { Event, RiskSignal } from "../../lib/model";
import { fieldNames } from "./fieldNames";

type Hit = {
  requestId: string;
  eventNo: number;
  action: string;
  authorizationVersion: number;
  signals: RiskSignal[];
};
type Result = {
  taskId: string;
  sourceEventId: string;
  historyHash: string;
  requests: Hit[];
};
export type Jump = { source: string; request: string };
const actions: Record<string, string> = {
  PAY: "付款",
  CREATE_ORDER: "下单",
  BOOK_MEETING: "预订",
};
function label(signal: RiskSignal) {
  if (signal.level === "VIOLATION")
    return (
      "字段违规 · " +
      signal.affectedFields.map((f) => fieldNames[f] ?? f).join("、")
    );
  return signal.level === "EXPOSURE" ? "签名交付 · 仅接触" : "显式依赖";
}

export function ForwardSources({
  taskId,
  events,
  busy,
  jump,
  untrusted,
}: {
  taskId: string;
  events: Event[];
  busy: boolean;
  jump: (value: Jump) => void;
  untrusted: boolean;
}) {
  const sources = events.filter(
    (e) => e.eventType === "INGEST" && e.sourceType === "EXTERNAL_UNTRUSTED",
  );
  const [source, setSource] = useState<string>();
  const selected = sources.find((e) => e.id === source);
  const head = events.at(-1)?.historyHash;
  const query = useQuery({
    queryKey: ["forward", taskId, source, head],
    enabled: !!source && !untrusted,
    queryFn: () =>
      api<Result>("/tasks/" + taskId + "/sources/" + source + "/requests"),
    gcTime: 0,
  });
  if (!sources.length) return null;
  const result = query.data;
  const valid =
    result &&
    result.taskId === taskId &&
    result.sourceEventId === source &&
    head === result.historyHash &&
    result.requests.every(
      (hit) =>
        events.some(
          (e) =>
            e.id === hit.requestId &&
            e.eventType === "EXEC_REQ" &&
            e.action === hit.action &&
            e.eventNo === hit.eventNo &&
            e.authorizationVersion === hit.authorizationVersion,
        ) &&
        hit.signals.length > 0 &&
        hit.signals.every(
          (s) =>
            s.sourceEventId === source && s.affectedRequestId === hit.requestId,
        ),
    );
  return (
    <section className="forward" id="forward">
      <h3>外部输入溯源</h3>
      <p>全任务按授权版本分别查询，仅分析外部不可信输入，不含普通商品报价。</p>
      {untrusted ? (
        <p className="bad">完整历史不可信，无法展示关联申请。</p>
      ) : (
        <>
          <div className="risk-links">
            {sources.map((e) => (
              <Button
                key={e.id}
                size="sm"
                variant={source === e.id ? "secondary" : "outline"}
                aria-pressed={source === e.id}
                isDisabled={busy}
                onPress={() => setSource(source === e.id ? undefined : e.id)}
              >
                查询输入 #{e.eventNo} · v{e.authorizationVersion}
              </Button>
            ))}
          </div>
          {source && (
            <div role="status">
              {query.isFetching ? (
                <p>正在核验完整历史…</p>
              ) : query.isError || !valid ? (
                <p className="bad">
                  无法核实完整历史或查询结果，请刷新后重试。
                </p>
              ) : (
                <>
                  <p>
                    {selected?.output.text ??
                      (selected?.output.payee
                        ? "外部收款方 · " + selected.output.payee
                        : "外部输入")}
                  </p>
                  <p>
                    {result.requests.length
                      ? "关联申请 · " + result.requests.length + " 项"
                      : "未到达关键申请"}
                  </p>
                  {result.requests.map((hit) => (
                    <Button
                      className="forward-hit"
                      key={hit.requestId}
                      variant="ghost"
                      isDisabled={busy}
                      onPress={() => jump({ request: hit.requestId, source })}
                    >
                      <span>
                        #{hit.eventNo}　{actions[hit.action] ?? hit.action}申请
                        · v{hit.authorizationVersion}
                        {hit.signals.map((s) => (
                          <small key={s.decisionEventId} data-level={s.level}>
                            {label(s)}
                          </small>
                        ))}
                      </span>
                      <ArrowUpRight size={16} aria-hidden="true" />
                    </Button>
                  ))}
                </>
              )}
            </div>
          )}
        </>
      )}
    </section>
  );
}
