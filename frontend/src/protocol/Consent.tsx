import { Button } from "@heroui/react";
import {
  type Agent,
  type View,
  type Grant,
  typeName,
  unbounded,
} from "./model";
export function Directory({ agents }: { agents: Agent[] }) {
  const marked = agents.some((a) =>
    Object.values(a.actions).some((x) =>
      Object.values(x.output).some((f) => f.marked),
    ),
  );
  return (
    <details className="registry">
      <summary>智能体自描述 · {agents.length} 个身份</summary>
      {!marked && <p>未声明敏感字段</p>}
      {agents.map((a) => (
        <details key={a.agentId}>
          <summary>
            {a.displayName || a.agentId} · {a.softwareVersion || "版本未声明"} ·{" "}
            {a.reporter === "adapter" ? "由适配程序代报" : "自行上报"} ·{" "}
            {a.expiresAt < Date.now()
              ? "已过期"
              : "有效至 " + new Date(a.expiresAt).toLocaleTimeString()}
          </summary>
          <p>
            {a.agentId} {a.description}
          </p>
          <code>{a.digest}</code>
          {Object.entries(a.actions).map(([k, x]) => (
            <p key={k}>
              {k} · {typeName[x.kind] ?? x.kind}{" "}
              {Object.entries(x.output)
                .map(([f, t]) => f + " · " + (t.origin || "来源未声明"))
                .join("，")}
            </p>
          ))}
        </details>
      ))}
    </details>
  );
}
export function Limits({ grant, agents }: { grant: Grant; agents: Agent[] }) {
  const free = unbounded(grant, agents);
  return (
    <>
      {!grant.actions.length && <p>仅查询，未授予执行权限。</p>}
      {grant.actions.map((k) => (
        <div key={k} className="permission">
          <b>{k}</b> · 最多 {grant.maxExecutions[k] ?? 1} 次{" "}
          {grant.reconfirm.includes(k) && <strong> · 需要再次确认</strong>}
          {Object.entries(grant.limits)
            .filter(([key]) => key.startsWith(k + "."))
            .map(([name, rule]) => (
              <div key={name}>
                {name.split(".")[1]}{" "}
                {Object.entries(rule)
                  .map(
                    ([op, v]) =>
                      (({ min: "≥", max: "≤", equals: "=", in: "属于" })[op] ??
                        op) +
                      " " +
                      String(v),
                  )
                  .join("，")}
              </div>
            ))}
        </div>
      ))}
      {!!free.length && (
        <p className="warning">未设上限的整数字段 · {free.join("、")}</p>
      )}
    </>
  );
}
export function Consent({
  view,
  agents,
  busy,
  confirm,
  leave,
}: {
  view: View;
  agents: Agent[];
  busy: boolean;
  confirm: () => void;
  leave: () => void;
}) {
  const latest = view.declarations.at(-1);
  if (!latest) return <p>等待入口声明</p>;
  const d = latest.declaration;
  return (
    <>
      <h1 tabIndex={-1}>核对声明与授权</h1>
      <div className="duo">
        <section>
          <h2>用户原文</h2>
          <p className="original">
            {
              view.events.filter((e) => e.originalRequest).at(-1)
                ?.originalRequest
            }
          </p>
          <h2>入口的理解</h2>
          <p>{d.goal}</p>
          <small>
            {view.entryAgent} · 第 {d.version} 版
          </small>
          <h2>计划调用</h2>
          <p>{d.plan.join("、") || "未列出"}</p>
          <small>计划与实际的差异只作展示。</small>
          <h2>关键数据</h2>
          {Object.entries(d.facts).map(([k, v]) => (
            <p key={k}>
              {k}　<b>{v}</b>
            </p>
          ))}
          <p>{d.keyFields.join("、")}</p>
        </section>
        <section>
          <h2>建议授权</h2>
          <Limits grant={d.requestedGrant} agents={agents} />
          <p>有效期一小时。确认后，编排方可在授权范围内登记调用。</p>
          <div className="buttons">
            <Button isDisabled={busy} onPress={confirm}>
              确认授权并运行
            </Button>
            <Button variant="outline" onPress={leave}>
              放弃
            </Button>
          </div>
        </section>
      </div>
      <Directory agents={agents} />
    </>
  );
}
