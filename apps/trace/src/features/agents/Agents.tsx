import { useLayoutEffect, useRef } from "react";
import type { Action, Agent } from "../../../../shared/src/model";

import { useAgents } from "../../protocol/useTask";
import {
  actionName,
  byImportance,
  fieldName,
  kinds,
  origins,
} from "../../../../shared/src/words";

import { groups, origin, upstream } from "./describe";

import { useSearchParams } from "react-router";
export function Signer({ id, label }: { id: string; label: string }) {
  const [params, set] = useSearchParams();
  return (
    <button
      className="jump signer"
      onClick={() => {
        params.set("agent", id);
        set(params, { preventScrollReset: true });
      }}
    >
      {label}
    </button>
  );
}
export function Agents() {
  const { data, error } = useAgents();
  return (
    <section className="page site-wrap directory">
      <h1>智能体</h1>
      <p>名称和说明由智能体签名上报，平台不核实内容。点名称查看完整自描述。</p>
      {error && <p role="alert">{error.message}</p>}
      {data &&
        groups(data).map(([name, members]) => (
          <section key={name}>
            <h2>{name}</h2>
            <table>
              <thead>
                <tr>
                  {["智能体", "做什么", "接在谁后面", "交出什么"].map((h) => (
                    <th key={h}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {members.map((a) => {
                  const actions = Object.values(a.actions);
                  const keys = [
                    ...new Set(actions.flatMap((x) => Object.keys(x.output))),
                  ];
                  return (
                    <tr key={a.agentId}>
                      <td>
                        <Signer
                          id={a.agentId}
                          label={a.displayName || "未填写"}
                        />
                        <small>{a.agentId}</small>
                      </td>
                      <td>{a.description || "未填写"}</td>
                      <td>{actions.map(upstream).join("、")}</td>
                      <td>
                        {keys.length
                          ? keys.slice(0, 2).map(fieldName).join("、") +
                            (keys.length > 2
                              ? " 等 " + keys.length + " 项"
                              : "")
                          : Object.keys(a.actions).map(actionName).join("、")}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </section>
        ))}
    </section>
  );
}
export function AgentDrawer() {
  const [params, set] = useSearchParams();
  const id = params.get("agent");
  return id ? (
    <Details
      id={id}
      close={() => {
        params.delete("agent");
        set(params, { replace: true, preventScrollReset: true });
      }}
    />
  ) : null;
}
function Details({ id, close }: { id: string; close: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  const { data, error } = useAgents();
  const agent = data?.find((a) => a.agentId === id);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    const prev = document.activeElement;
    dialog.showModal();
    return () => {
      dialog.close();
      if (prev instanceof HTMLElement) prev.focus({ preventScroll: true });
    };
  }, []);
  return (
    <dialog
      ref={ref}
      aria-label="智能体自描述"
      onCancel={(e) => {
        e.preventDefault();
        close();
      }}
      onClick={(e) => {
        if (
          e.target === ref.current &&
          e.clientX < e.currentTarget.getBoundingClientRect().left
        )
          close();
      }}
    >
      <button className="choice" onClick={close}>
        关闭
      </button>
      <p>名称和说明由智能体自报，平台不核实。</p>
      {agent ? (
        <>
          <Description agent={agent} />
          <details>
            <summary>完整登记信息</summary>
            <pre>{JSON.stringify(agent, null, 2)}</pre>
          </details>
        </>
      ) : (
        <p>{error?.message ?? (data ? "未找到这份登记" : "正在读取…")}</p>
      )}
    </dialog>
  );
}
function Description({ agent }: { agent: Agent }) {
  const expired = agent.expiresAt < Date.now();
  const sensitive = Object.values(agent.actions).some((a) =>
    Object.values(a.output).some((f) => f.marked),
  );
  return (
    <section className="panel">
      <h2>{agent.displayName || "未填写"}</h2>
      <p>{agent.description || "未填写"}</p>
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
