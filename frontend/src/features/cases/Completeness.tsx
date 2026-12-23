import { Button } from "@heroui/react";
import { useQuery } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { api } from "../../lib/api";
import type { Graph } from "../../lib/model";
import { callName, calls, gapText } from "./calls";

type Reconciliation = {
  entries: { attemptId: string; agentId: string; status: string }[];
};
const differences: Record<string, string> = {
  MATCH: "一致",
  PLATFORM_MISSING: "商户有记录，平台没有收到回执",
  MERCHANT_MISSING: "平台有回执，商户账本里没有",
  CONTENT_MISMATCH: "两边内容不一致",
};

export function Completeness({
  id,
  graph,
  next,
}: {
  id: string;
  graph: Graph;
  next: ReactNode;
}) {
  const rows = calls(graph);
  const gaps = graph.run?.gaps ?? [];
  const matched = rows.every((r) => r.state.tone !== "bad");
  return (
    <>
      <div className="halves">
        <section className="panel">
          <h2>三份说法对得上吗</h2>
          <p className="muted">
            编排方登记、对方上报结果、编排方确认。数字是证据编号。
          </p>
          <div className="scroll">
            <table className="calls">
              <thead>
                <tr>
                  <th>调用</th>
                  <th>登记</th>
                  <th>结果</th>
                  <th>确认</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => (
                  <tr key={r.id}>
                    <td>{r.name}</td>
                    <td>#{r.intent.eventNo}</td>
                    <td>
                      {r.result
                        ? `#${r.result.eventNo}${r.result.eventType === "FAILURE" ? " 失败" : ""}`
                        : "没有"}
                    </td>
                    <td>
                      {r.receipt
                        ? "看回执"
                        : r.confirmed
                          ? "#" + r.confirmed.eventNo
                          : "没有"}
                    </td>
                    <td>
                      <span className={"tag " + r.state.tone}>
                        {r.state.label}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
        <div className="stack">
          <section className="panel">
            <h2>还缺什么</h2>
            {gaps.length ? (
              <>
                <ul className="facts">
                  {gaps.map((code) => (
                    <li key={code}>
                      <span>
                        {gapText(code)}
                        <code>{code}</code>
                      </span>
                      <span className="tag bad">缺口</span>
                    </li>
                  ))}
                </ul>
                {matched && (
                  <p>
                    调用都对得上，不等于依据齐全。平台还会检查该用的输入是否真的用上了，来源是否可信。
                  </p>
                )}
              </>
            ) : (
              <p>平台没有发现缺口。必要的报价都在，也都进入了比价。</p>
            )}
          </section>
          <Ledger id={id} revision={graph.events.length} />
        </div>
      </div>
      <div className="button-row">{next}</div>
    </>
  );
}

function Ledger({ id, revision }: { id: string; revision: number }) {
  const { data, isError, isFetching, refetch } = useQuery({
    queryKey: ["reconciliation", id, revision],
    queryFn: () => api<Reconciliation>(`/tasks/${id}/reconciliation`),
  });
  const different = data?.entries.filter((e) => e.status !== "MATCH").length;
  return (
    <section className="panel" aria-label="商户对账">
      <h2>和商户账本对账</h2>
      {data ? (
        <>
          <p>
            刚刚读取商户签名的清单，逐笔核对了 {data.entries.length} 条记录，
            {different ? `${different} 条有差异。` : "全部一致。"}
          </p>
          <ul className="facts">
            {data.entries.map((e, i) => (
              <li key={e.attemptId}>
                <span>
                  {e.agentId === "Merchant"
                    ? receipt(data, i)
                    : callName(e.agentId)}
                </span>
                <span
                  className={`tag ${e.status === "MATCH" ? "good" : "bad"}`}
                >
                  {differences[e.status] ?? e.status}
                </span>
              </li>
            ))}
          </ul>
        </>
      ) : isError ? (
        <>
          <p role="alert">暂时读不到商户账本，不能据此判断是否一致。</p>
          <Button
            variant="outline"
            size="sm"
            isPending={isFetching}
            onPress={() => void refetch()}
          >
            重新对账
          </Button>
        </>
      ) : (
        <p role="status">正在读取商户账本…</p>
      )}
    </section>
  );
}

// Merchant entries carry no action. The order always precedes the payment.
function receipt({ entries }: Reconciliation, index: number) {
  const first = entries.findIndex((e) => e.agentId === "Merchant");
  return index === first ? "商户接单" : "商户收款";
}
