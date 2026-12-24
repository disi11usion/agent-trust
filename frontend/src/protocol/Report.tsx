import { Button } from "@heroui/react";
import { useState } from "react";
import { Link } from "react-router";
import { Audit, Calls, Gaps, Notices } from "./Completeness";
import { Conclusions, Pending } from "./Conclusions";
import { Limits } from "./Consent";
import { EvidenceRecord, typeText } from "./Evidence";
import { ExecutionPoints, TraceLink } from "./ExecutionPoints";
import { FieldTable } from "./Fields";
import { Graph } from "./Graph";
import type { Agent, View } from "./model";
import { Raw } from "./Raw";
import { drifted, steps, YOU } from "./story";
import type { Task } from "./useTask";
import { actionName, agentName } from "./words";

export function Report({
  v,
  agents,
  task,
}: {
  v: View;
  agents: Agent[];
  task: Task;
}) {
  const [raw, setRaw] = useState(false);
  const [audit, setAudit] = useState(false);
  const [picked, pick] = useState("");
  const events = v.events.filter((e) => e.content);
  const requests = events.filter((e) => e.eventType === "EXEC_REQ");
  // Open the request whose values changed, that is where a reader would start.
  const row =
    v.events.find((e) => e.id === picked) ??
    requests.find(drifted) ??
    requests[0] ??
    events[0];
  const step = steps(v).findLast((s) => s.event === row);
  return (
    <Raw value={raw}>
      <div className="head60">
        <h1 tabIndex={-1}>任务证据</h1>
        <div className="button-row">
          <Button variant="outline" onPress={() => setRaw(!raw)}>
            {raw ? "只看中文" : "显示原始字段"}
          </Button>
          <Button variant="outline" onPress={task.refresh}>
            重新核验
          </Button>
        </div>
      </div>
      <p className="say">{v.originalRequest}</p>
      <Pending view={v} busy={task.busy} again={task.again} />
      <Conclusions view={v} />
      <ExecutionPoints view={v} />
      <div className="halves reading-pair">
        <section className="panel">
          <h2>调用图</h2>
          <p className="muted">
            点一个节点，看它留下的证据。实线表示用到了，虚线表示给了但没用。
          </p>
          <Graph
            view={v}
            agents={agents}
            current={row && (row.eventType === "AUTHORIZE" ? YOU : row.id)}
            select={(id) =>
              pick(
                id === YOU
                  ? (v.events.find((e) => e.eventType === "AUTHORIZE")?.id ??
                      "")
                  : id,
              )
            }
            controls
          />
        </section>
        {row && (
          <section className="panel">
            <label>
              查看结果
              <select value={row.id} onChange={(e) => pick(e.target.value)}>
                {v.events
                  .filter((e) => e.content || e === row)
                  .map((e) => (
                    <option key={e.id} value={e.id}>
                      #{e.eventNo} {agentName(e.agentId)}{" "}
                      {raw ? e.action : actionName(e.action)}
                      {v.unused.includes(e.id) ? "，未引用" : ""}
                    </option>
                  ))}
              </select>
            </label>
            {step && <p>{step.text}</p>}
            <TraceLink view={v} event={row} />
            <EvidenceRecord view={v} event={row} />
            <h3>字段来源</h3>
            <FieldTable view={v} event={row} />
          </section>
        )}
      </div>
      <div className="halves">
        <section className="panel">
          <h2>证据全不全</h2>
          <Gaps view={v} />
          <Calls view={v} />
        </section>
        <section className="panel">
          <h2>值得留意，但不算缺口</h2>
          <Notices view={v} />
          <Button variant="outline" onPress={() => setAudit(true)}>
            读取对账清单
          </Button>
          {audit && <Audit view={v} />}
        </section>
      </div>
      <section className="panel">
        <details>
          <summary>完整事件，{v.events.length} 条</summary>
          {v.events.map((e) => (
            <details key={e.id}>
              <summary>
                #{e.eventNo} {agentName(e.agentId)}{" "}
                {raw ? e.eventType : typeText(e.eventType)}{" "}
                {raw ? e.action : actionName(e.action)}
              </summary>
              <TraceLink view={v} event={e} />
              <pre>{JSON.stringify(e, null, 2)}</pre>
            </details>
          ))}
        </details>
        <details>
          <summary>申请参数和摘要</summary>
          {v.proposals.map((p) => (
            <p key={p.id}>
              {actionName(p.action)} <code>{p.requestHash}</code>
            </p>
          ))}
        </details>
        <details>
          <summary>声明与授权，第 {v.version} 版</summary>
          {v.declarations.map((d) => (
            <p key={d.digest}>
              {d.declaration.goal}，计划调用
              {d.declaration.plan.map(agentName).join("、")}{" "}
              {d.declaration.reason}
            </p>
          ))}
          {v.authorization && (
            <Limits grant={v.authorization.grant} agents={agents} />
          )}
        </details>
        <p>
          <Link to="/agents">查看智能体的自我说明</Link>
        </p>
        {!v.revoked && (
          <Button variant="ghost" isDisabled={task.busy} onPress={task.revoke}>
            撤销授权
          </Button>
        )}
      </section>
    </Raw>
  );
}
