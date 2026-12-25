import { useState } from "react";
import type { Action, Agent } from "../../../../shared/src/model";
import { demo } from "../../../../shared/src/plugin";
import { useAgents } from "../../protocol/useTask";
import {
  actionName,
  agentName,
  byImportance,
  fieldName,
  kinds,
  origins,
} from "../../../../shared/src/words";
import { Approval } from "./Approval";
import { groups, origin, upstream } from "./describe";

export function Agents() {
  const { data, error } = useAgents();
  const [picked, pick] = useState("OrderAgent");
  const agent = data?.find((a) => a.agentId === picked) ?? data?.[0];
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1}>每个智能体，先说清自己</h1>
      <p>
        接入证据链平台前，智能体要交一份签名的自我说明：会做什么、接谁的结果、每个字段从哪来。证据链平台按它核对，所以加一种新智能体不用改它的代码。
      </p>
      {error && (
        <p role="alert" className="notice" data-tone="bad">
          {error.message}
        </p>
      )}
      {agent && (
        <div className="directory">
          <div className="identities">
            {groups(data!).map(([group, members]) => (
              <div key={group} role="group" aria-label={group}>
                <h2>{group}</h2>
                {members.map((a) => (
                  <button
                    key={a.agentId}
                    aria-pressed={a === agent}
                    onClick={() => pick(a.agentId)}
                  >
                    {a.displayName || agentName(a.agentId)}
                    <small>{a.agentId}</small>
                  </button>
                ))}
              </div>
            ))}
          </div>
          <div className="stack" aria-live="polite">
            <Description agent={agent} />
            <Approval key={agent.agentId} agent={agent} />
          </div>
        </div>
      )}
    </div>
  );
}

function Description({ agent }: { agent: Agent }) {
  const expired = agent.expiresAt < Date.now();
  const sensitive = Object.values(agent.actions).some((a) =>
    Object.values(a.output).some((f) => f.marked),
  );
  return (
    <section className="panel">
      <h2>{agent.displayName || agentName(agent.agentId)}</h2>
      <p>{agent.description || demo?.names.agents[agent.agentId]?.duty}</p>
      <p className="muted">
        {agent.agentId}，版本 {agent.softwareVersion || "未声明"}，
        {agent.reporter === "adapter" ? "由适配程序代报" : "自行上报"}，
        {expired
          ? "已过期"
          : `有效至 ${new Date(agent.expiresAt).toLocaleTimeString("zh-CN")}，到期前会自动续报`}
        。{!sensitive && "没有声明敏感字段。"}
      </p>
      {Object.entries(agent.actions).map(([name, action]) => (
        <Fields key={name} name={name} action={action} />
      ))}
    </section>
  );
}

function Fields({ name, action }: { name: string; action: Action }) {
  const fields = byImportance(Object.entries(action.output), ([k]) => k);
  return (
    <>
      <h3>
        {actionName(name)}（{kinds[action.kind] ?? action.kind}）{" "}
        <code>{name}</code>
      </h3>
      <p>
        接在谁后面：{upstream(action)}。
        {!!action.retry &&
          `超过 ${(action.timeoutMs ?? 0) / 1000} 秒没有结果，可以重试 ${action.retry} 次。`}
      </p>
      {fields.length ? (
        <table className="fields">
          <thead>
            <tr>
              <th>字段</th>
              <th>怎么来的</th>
              <th>证据链平台怎么核对</th>
            </tr>
          </thead>
          <tbody>
            {fields.map(([key, field]) => {
              const [how, checked] = origins[field.origin] ?? [
                field.origin || "没有声明",
                "只记录",
              ];
              return (
                <tr key={key}>
                  <td>
                    <b>{fieldName(key)}</b>
                    <small>{key}</small>
                  </td>
                  <td>
                    {how}
                    {!!field.from?.length && (
                      <small>{origin(field.from)}</small>
                    )}
                  </td>
                  <td>{checked}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      ) : (
        <p className="muted">
          这个动作没有输出字段。它的理解写在任务声明里，由你确认。
        </p>
      )}
    </>
  );
}
