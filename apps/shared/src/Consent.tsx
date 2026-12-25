import { type Agent, type Grant, unbounded } from "./model";
import { Tag, Term } from "./Raw";
import { actionName, byImportance, fieldName, valueText } from "./words";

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
