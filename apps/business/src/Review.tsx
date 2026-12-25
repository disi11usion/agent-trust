import { Button } from "@heroui/react";
import { Link } from "react-router";
import type { View, Agent } from "../../shared/src/model";
import { Limits } from "../../shared/src/Consent";
import {
  actionName,
  agentName,
  fieldName,
  valueText,
} from "../../shared/src/words";
import { requests, sentence, goals } from "./options";

export function Review({
  view,
  agents,
  busy,
  confirm,
}: {
  view: View;
  agents: Agent[];
  busy: boolean;
  confirm: () => void;
}) {
  const latest = view.declarations.at(-1)!;
  const text =
    view.events.find((e) => e.id === latest.userRequestEventId)
      ?.originalRequest ?? view.originalRequest;
  const q = requests.find((r) => sentence(r) === text);
  const { facts, goal, requestedGrant: g, plan } = latest.declaration;
  const rows: [string, string | undefined, string][] = [];
  const selected: Record<string, string | undefined> = {
    attendees: q?.who,
    durationMinutes: q?.minutes && q.minutes + " 分钟",
    required: q?.shops && (q.shops === "2" ? "两家" : "三家"),
    budgetMinor: q?.cap && q.cap + " 元",
  };
  for (const [k, v] of Object.entries(facts)) {
    rows.push([fieldName(k), selected[k], valueText(k, v)]);
  }
  rows.push([
    "办理目标",
    q?.goal ? goals[q.goal] : q?.kind === "meet" ? "预约会议" : undefined,
    goal,
  ]);
  for (const action of g.actions) {
    const limits = Object.entries(g.limits)
      .filter(([k]) => k.startsWith(action + "."))
      .map(([key, rule]) => {
        const k = key.split(".")[1];
        return (
          fieldName(k) +
          Object.entries(rule)
            .map(
              ([op, v]) =>
                ((
                  ({
                    max: "不超过",
                    min: "不低于",
                    equals: "为",
                    in: "限于",
                  }) as Record<string, string>
                )[op] ?? op) + valueText(k, String(v)),
            )
            .join("、")
        );
      });
    rows.push([
      actionName(action),
      undefined,
      [
        ...limits,
        "最多 " + g.maxExecutions[action] + " 次",
        g.reconfirm.includes(action) && "执行前再次确认",
      ]
        .filter(Boolean)
        .join("，"),
    ]);
  }
  if (!g.actions.length)
    rows.push(["执行权限", undefined, "只允许查询，不能下单或付款"]);
  return (
    <section className="review">
      <h1>核对助手的理解</h1>
      <p>你的需求是“{text}”。</p>
      <table>
        <thead>
          <tr>
            <th>项目</th>
            <th>你的选择</th>
            <th>助手会这样办</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(([name, picked, actual], i) => (
            <tr key={i}>
              <td>{name}</td>
              <td>{picked ? <mark>{picked}</mark> : <small>没有选</small>}</td>
              <td>{actual}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <p>没有选的项目来自助手声明和授权时加上的限制。请核对后再授权。</p>
      <details>
        <summary>查看签名声明和完整授权范围</summary>
        <p>{plan.map(agentName).join("、")}</p>
        <Limits grant={g} agents={agents} />
      </details>
      <div className="spread">
        <Link to="/app">修改需求</Link>
        <Button isDisabled={busy} onPress={confirm}>
          确认授权并运行
        </Button>
      </div>
    </section>
  );
}
