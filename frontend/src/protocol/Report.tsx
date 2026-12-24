import { Button } from "@heroui/react";
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { type Agent, type View, type Proposal, api } from "./model";
import { Graph } from "./Graph";
import { Directory, Limits } from "./Consent";
import { demo } from "./plugin";

export function Report({
  v,
  agents,
  busy,
  again,
  revoke,
  refresh,
}: {
  v: View;
  agents: Agent[];
  busy: boolean;
  again: (p: Proposal) => void;
  revoke: () => void;
  refresh: () => void;
}) {
  const [audit, set] = useState(false);
  const proof = useQuery({
    queryKey: ["audit", v.taskId, v.events.length],
    enabled: audit,
    queryFn: () =>
      api<{ entries: { agentId: string; status: string; digest?: string }[] }>(
        "tasks/" + v.taskId + "/reconciliation",
      ),
  });
  const note = demo?.judge(v);
  const issues = v.events.filter(
    (e) =>
      e.eventType === "FAILURE" ||
      (e.sourceType === "EXTERNAL_UNTRUSTED" && e.content) ||
      v.unused.includes(e.id) ||
      e.differences?.length,
  );
  return (
    <>
      <div className="head60">
        <h1 tabIndex={-1}>任务证据</h1>
        <Button variant="outline" onPress={refresh}>
          重新核验
        </Button>
      </div>
      <p className="original">{v.originalRequest}</p>
      <section aria-live="polite">
        <h2>平台结论</h2>
        {v.revoked && <p className="bad">授权已撤销</p>}
        {v.state === "RUNNING" && <p>正在接收上报…</p>}
        {v.state === "INTERRUPTED" && (
          <p className="bad">运行中断，执行状态需核对回执。</p>
        )}
        {!v.proposals.length && v.state === "ENDED" && <p>没有执行申请</p>}
        {v.proposals.map((p) => (
          <article key={p.id} className="proposal60">
            <div>
              <b>{p.action}</b>　{p.executed ? "已执行" : "未收到执行回执"}
              <p
                className={
                  p.assessment.value === "TRUSTED"
                    ? "good"
                    : p.canConfirm
                      ? "warning"
                      : "bad"
                }
              >
                {p.assessment.value === "TRUSTED"
                  ? "证据完整、来源可查、操作在授权范围内"
                  : p.canConfirm
                    ? "需要再次确认"
                    : "未签发可信结论"}{" "}
                · {p.assessment.reasonCode}
              </p>
              <details>
                <summary>申请参数和摘要</summary>
                <code>{p.requestHash}</code>
                {Object.entries(p.content).map(([k, x]) => (
                  <p key={k}>
                    {k}　{x}
                  </p>
                ))}
              </details>
              {p.canConfirm && (
                <p>
                  {Object.entries(p.content)
                    .map(([k, x]) => k + " " + x)
                    .join(" · ")}
                </p>
              )}
            </div>
            {p.canConfirm && !v.revoked && (
              <Button isDisabled={busy} onPress={() => again(p)}>
                确认 {p.action}
              </Button>
            )}
          </article>
        ))}
        {v.events.flatMap(
          (e) =>
            e.lineage
              ?.filter((f) => f.state === "PARAMETER_DRIFT")
              .map((f) => (
                <p className="bad" key={e.id + f.field}>
                  #{e.eventNo} {e.agentId} · {f.field} 偏移，来源{" "}
                  {Object.values(f.sources).join("、")}，实际 {f.actual}
                </p>
              )) ?? [],
        )}
        {v.gaps.length > 0 && (
          <p className="warning">待核对的调用 · {v.gaps.length}</p>
        )}
      </section>
      {note && (
        <aside className="demo-note">
          <b>演示判断，不是平台结论</b>
          <p>{note}</p>
        </aside>
      )}
      <section>
        <h2>计划与实际</h2>
        <p>
          计划内未调用 · {v.missingAgents.join("、") || "无"}　计划外调用 ·{" "}
          {v.extraAgents.join("、") || "无"}
        </p>
        {issues.map((e) => (
          <p key={e.id} className="warning">
            #{e.eventNo} {e.agentId} ·{" "}
            {e.content?.error ??
              (e.differences?.length
                ? "转交偏移"
                : e.sourceType === "EXTERNAL_UNTRUSTED"
                  ? "接触外部文本"
                  : "未引用")}{" "}
            {e.differences
              ?.map((x) => x.field + " " + x.expected + " → " + x.actual)
              .join("、")}
          </p>
        ))}
      </section>
      <Graph v={v} agents={agents} />
      <section>
        <details>
          <summary>完整事件 · {v.events.length} 条</summary>
          {v.events.map((e) => (
            <details key={e.id}>
              <summary>
                #{e.eventNo}　{e.agentId}　{e.eventType}　{e.action} {e.state}
              </summary>
              <code>{e.eventHash}</code>
              <pre>{JSON.stringify(e, null, 2)}</pre>
            </details>
          ))}
        </details>
        <details>
          <summary>声明与授权 · 第 {v.version} 版</summary>
          {v.declarations.map((d) => (
            <p key={d.digest}>
              {d.declaration.goal} · {d.declaration.plan.join("、")}{" "}
              {d.declaration.reason}
            </p>
          ))}
          {v.authorization && (
            <Limits grant={v.authorization.grant} agents={agents} />
          )}
        </details>
        <Directory agents={agents} />
        <div className="buttons">
          <Button
            variant="outline"
            onPress={() => {
              set(true);
              if (audit) void proof.refetch();
            }}
          >
            读取对账清单
          </Button>
          {!v.revoked && (
            <Button variant="ghost" isDisabled={busy} onPress={revoke}>
              撤销授权
            </Button>
          )}
        </div>
        {proof.isError && <p>对账服务不可用</p>}
        {proof.data?.entries.map((x, i) => (
          <p key={i}>
            {x.agentId} · {x.status}　<code>{x.digest?.slice(0, 16)}</code>
          </p>
        ))}
      </section>
    </>
  );
}
