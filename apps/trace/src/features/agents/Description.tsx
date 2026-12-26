import { AgentIcon } from "./AgentIcon";
import type { Action, Agent } from "../../../../shared/src/model";
import {
  actionName,
  byImportance,
  fieldName,
  kinds,
  origins,
} from "../../../../shared/src/words";
import { origin, upstream } from "./describe";
export function Full({ agent }: { agent: Agent }) {
  return (
    <details>
      <summary>完整登记信息</summary>
      <pre>{JSON.stringify(agent, null, 2)}</pre>
    </details>
  );
}
export function Description({ agent }: { agent: Agent }) {
  const expired = agent.expiresAt < Date.now();
  const sensitive = Object.values(agent.actions).some((a) =>
    Object.values(a.output).some((f) => f.marked),
  );
  return (
    <section className="panel">
      <h2>
        <AgentIcon id={agent.agentId} />
        {agent.displayName || "未填写"}
        <small>{agent.agentId}</small>
      </h2>
      <p>{agent.description || "未填写"}</p>
      <p className="muted">
        <span>
          {agent.protocolVersions
            ?.map((version) =>
              version === 60
                ? "AgentTrust 自描述证据协议（v60）"
                : `协议 v${version}`,
            )
            .join("、") || "协议版本未提供"}
        </span>
        <br />
        软件版本 {agent.softwareVersion || "未声明"} · 契约{" "}
        {agent.contractVersion ? "v" + agent.contractVersion : "未提供"}
        <br />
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
                    <small>
                      {key} · {field.type}
                    </small>
                  </td>
                  <td>
                    {how}
                    {!!field.from?.length && (
                      <>
                        <small>{origin(field.from)}</small>
                        <small>{field.from.join("、")}</small>
                      </>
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
