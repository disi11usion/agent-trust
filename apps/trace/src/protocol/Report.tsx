import { Audit } from "./Audit";
import { Button } from "@heroui/react";
import { useState } from "react";
import { Link, useSearchParams, useNavigate } from "react-router";
import { AuthorizationPanel, GrantHeading } from "./AuthorizationPanel";
import { title, versionView } from "../../../shared/src/authorization";
import { Calls, Gaps, Notices } from "./Completeness";
import { Conclusions } from "../../../shared/src/Conclusions";
import { EvidenceRecord, typeText } from "./Evidence";
import { ExecutionPoints, TraceLink, traceUrl } from "./ExecutionPoints";
import { FieldTable } from "./Fields";
import { Graph } from "./Graph";
import type { Agent, View } from "../../../shared/src/model";
import { Raw } from "../../../shared/src/Raw";
import { drifted, steps, YOU } from "./story";
import type { Task } from "./useTask";
import { actionName, agentName } from "../../../shared/src/words";

export function Report({
  v: full,
  agents,
  task,
}: {
  v: View;
  agents: Agent[];
  task: Task;
}) {
  const [params, update] = useSearchParams();
  const requested = params.get("version");
  const g = full.authorizationHistory.find(
    (g) =>
      String(g.authorizationVersion) === (requested ?? String(full.version)),
  );
  const [raw, setRaw] = useState(false);
  if (!g)
    return (
      <p role="alert">
        找不到该授权版本。
        <Link to={"/" + full.taskId}>返回当前版本</Link>
      </p>
    );
  const historical = g.authorizationVersion !== full.version;
  const v = versionView(full, g);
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
      <section className="panel grant-panel">
        <div className="head60">
          <GrantHeading grant={g} />
          <select
            aria-label="查看授权版本"
            value={g.authorizationVersion}
            onChange={(e) =>
              update(
                e.target.value === String(full.version)
                  ? {}
                  : { version: e.target.value },
              )
            }
          >
            {full.authorizationHistory.map((x) => (
              <option key={x.authorizationId} value={x.authorizationVersion}>
                {title(x)} ·{" "}
                {x.authorizationVersion === full.version ? "当前" : "只读"}
              </option>
            ))}
          </select>
        </div>
        {historical && (
          <p className="muted">
            正在只读查看历史授权。当前任务为授权 v{full.version}。
          </p>
        )}
        <AuthorizationPanel key={g.authorizationId} view={full} grant={g} />
      </section>
      <VersionReport
        key={g.authorizationId}
        v={v}
        raw={raw}
        task={historical ? undefined : task}
        agents={historical ? [] : agents}
      />
    </Raw>
  );
}

function VersionReport({
  v,
  task,
  raw,
  agents,
}: {
  v: View;
  task?: Task;
  raw: boolean;
  agents: Agent[];
}) {
  const navigate = useNavigate();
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
    <>
      {task && (
        <>
          {v.proposals.some((p) => p.canConfirm) && (
            <a className="jump" href={"/trace-api/business?task=" + v.taskId}>
              有申请待确认，前往业务端
            </a>
          )}
          <Conclusions view={v} />
        </>
      )}
      <ExecutionPoints view={v} />
      <div className="halves reading-pair">
        <section className="panel">
          <h2>调用图</h2>
          <p className="muted">
            点击节点从该事件反向追溯。灰色表示未引用或失败。
          </p>
          <Graph
            view={v}
            agents={agents}
            current={row && (row.eventType === "AUTHORIZE" ? YOU : row.id)}
            select={(id) => {
              const event =
                id === YOU
                  ? v.events.find((e) => e.eventType === "AUTHORIZE")?.id
                  : id;
              if (event)
                navigate(traceUrl(v, event), { preventScrollReset: true });
            }}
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
          {task && (
            <Button variant="outline" onPress={() => setAudit(true)}>
              读取对账清单
            </Button>
          )}
          {audit && <Audit view={v} />}
        </section>
      </div>
      <section className="panel">
        <details>
          <summary>本版完整事件，{v.events.length} 条</summary>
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
          {requests.map((p) => (
            <p key={p.id}>
              #{p.eventNo} {actionName(p.action)} <code>{p.eventHash}</code>
            </p>
          ))}
        </details>
        <p>
          <Link to="/agents">查看智能体的自我说明</Link>
        </p>
        {task && (
          <a href={"/trace-api/business?task=" + v.taskId}>去业务端管理授权</a>
        )}
      </section>
    </>
  );
}
