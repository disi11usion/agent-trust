import { useQuery } from "@tanstack/react-query";
import type { View } from "../../../shared/src/model";
import { State } from "../../../shared/src/Raw";
import { agentName, auditState } from "../../../shared/src/words";
import { api } from "./api";

type Entry = { agentId: string; status: string; digest?: string };
type Comparison = { status: string; entries: Entry[]; executors: Entry[] };

export function Audit({ view }: { view: View }) {
  const audit = useQuery({
    queryKey: ["audit", view.taskId, view.integrity.historyHash],
    queryFn: () => api<Comparison>("tasks/" + view.taskId + "/reconciliation"),
  });
  if (audit.isError)
    return <p role="alert">对账未完成。{audit.error.message}</p>;
  if (!audit.data) return <p>正在读取对方的账本…</p>;
  return <AuditResults result={audit.data} />;
}

export function AuditResults({ result }: { result: Comparison }) {
  return (
    <>
      <p>对账覆盖整个任务及全部授权版本。</p>
      {result.status === "NOT_CONFIGURED" && <p>未配置执行方，无法对账。</p>}
      {result.status === "INCOMPLETE" && <p>部分执行方未完成对账。</p>}
      <ul className="checks">
        {[...result.executors, ...result.entries].map((x, i) => (
          <li key={i}>
            <span>
              {agentName(x.agentId)}
              {x.digest && (
                <small>
                  回执摘要 <code>{x.digest.slice(0, 16)}…</code>
                </small>
              )}
            </span>
            <State code={x.status} state={auditState(x.status)} />
          </li>
        ))}
      </ul>
    </>
  );
}
