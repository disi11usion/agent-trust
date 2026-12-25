import { Button } from "@heroui/react";
import type { ReactNode } from "react";
import { type Agent, type Grant, type View, unbounded } from "./model";
import { Tag, Term } from "./Raw";
import {
  actionName,
  agentName,
  byImportance,
  fieldName,
  valueText,
} from "./words";

const operators: Record<string, string> = {
  min: "不低于",
  max: "不超过",
  equals: "必须是",
  in: "只能是",
};
const compare = (op: string, value: unknown) =>
  /^\d\d:\d\d$/.test(String(value))
    ? ({ min: "不早于", max: "不晚于" }[op] ?? operators[op] ?? op)
    : (operators[op] ?? op);
const say = (field: string, value: unknown) =>
  [value]
    .flat()
    .map((v) => valueText(field, String(v)))
    .join(" 或 ");

export function Limits({ grant, agents }: { grant: Grant; agents: Agent[] }) {
  const free = unbounded(grant, agents);
  const fields = free.map((key) => {
    const [action, field] = key.split(".");
    return actionName(action) + "的" + fieldName(field);
  });
  return (
    <>
      {!grant.actions.length && <p>仅查询，未授予执行权限。</p>}
      <ul className="checks">
        {grant.actions.map((action) => (
          <li key={action} className="permission">
            <span>
              <b>
                <Term text={actionName(action)} raw={action} />
              </b>
              <small>最多 {grant.maxExecutions[action] ?? 1} 次</small>
              {byImportance(
                Object.entries(grant.limits).filter(([key]) =>
                  key.startsWith(action + "."),
                ),
                ([key]) => key.slice(action.length + 1),
              ).map(([key, rule]) => {
                const field = key.slice(action.length + 1);
                return (
                  <small key={key}>
                    <Term text={fieldName(field)} raw={field} />
                    {Object.entries(rule)
                      .map(([op, v]) => compare(op, v) + " " + say(field, v))
                      .join("，")}
                  </small>
                );
              })}
            </span>
            {grant.reconfirm.includes(action) && (
              <Tag tone="wait" label="执行前再问你一次" />
            )}
          </li>
        ))}
      </ul>
      {!!free.length && (
        <p className="warning">这些数字没有上限：{fields.join("、")}</p>
      )}
    </>
  );
}

/** Original words, the entry agent's reading, and the permission to sign, in that order. */
export function Consent({
  view,
  agents,
  busy,
  done,
  confirm,
  children,
}: {
  view: View;
  agents: Agent[];
  busy: boolean;
  // Already authorized. The same page then only shows what was agreed.
  done?: boolean;
  confirm: () => void;
  children?: ReactNode;
}) {
  const active = view.authorizationHistory.find(
    (g) => g.authorizationVersion === view.version,
  );
  const latest =
    done && active
      ? view.declarations.find((d) => d.eventId === active.declarationEventId)
      : view.declarations.at(-1);
  if (!latest) return <p>等待入口声明</p>;
  const d = latest.declaration;
  const facts = Object.entries(d.facts);
  return (
    <div className="columns consent">
      <section className="panel">
        <h2>你的原话</h2>
        <p className="say">
          {
            view.events.find((e) => e.id === latest.userRequestEventId)
              ?.originalRequest
          }
        </p>
        <p className="muted">
          证据链平台先原样保存，一个字也不改，也不去理解它。
        </p>
      </section>
      <section className="panel">
        <h2>入口智能体的理解</h2>
        <p className="say">{d.goal}</p>
        <p>打算调用：{d.plan.map(agentName).join("、") || "未列出"}</p>
        {facts.length > 0 && (
          <p>
            它读出的条件：
            {facts
              .map(([k, v]) => `${fieldName(k)} ${valueText(k, v)}`)
              .join("，")}
          </p>
        )}
        {d.reason && <p>原因：{d.reason}</p>}
        <p className="muted">
          这是{agentName(view.entryAgent)}自己的说法，已签名，第 {d.version}{" "}
          版。证据链平台只保存，不判断对错。
        </p>
      </section>
      <section className="panel own">
        <h2>{done ? "你授权了的事" : "你要授权的事"}</h2>
        <Limits
          grant={
            done && view.authorization
              ? view.authorization.grant
              : d.requestedGrant
          }
          agents={done ? [] : agents}
        />
        <p className="muted">
          {done && active
            ? "授权有效截止 " +
              new Date(active.expiresAt).toLocaleString("zh-CN")
            : "一小时内有效，随时可以撤销。"}
        </p>
        <div className="button-row">
          {done ? (
            <b>已确认授权</b>
          ) : (
            <Button isDisabled={busy} onPress={confirm}>
              确认授权并运行
            </Button>
          )}
          {children}
        </div>
      </section>
    </div>
  );
}
