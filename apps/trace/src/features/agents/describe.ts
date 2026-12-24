import type { Action, Agent } from "../../../../shared/src/model";
import { demo } from "../../../../shared/src/plugin";
import { actionName, agentName, fieldName } from "../../../../shared/src/words";

/** Group known demo agents. New identities appear on their own without code changes. */
export function groups(agents: Agent[]) {
  const known = demo?.names.agents ?? {};
  const order = Object.keys(known);
  const rank = (a: Agent) => order.indexOf(a.agentId) + 1 || 999;
  const result = new Map<string, Agent[]>();
  for (const a of agents.toSorted((x, y) => rank(x) - rank(y))) {
    const group = known[a.agentId]?.group ?? "已登记";
    result.set(group, [...(result.get(group) ?? []), a]);
  }
  return [...result];
}

/** Where the contract says a field comes from, such as SCHEDULE.start or input.payee. */
export function origin(from: string[] = []) {
  const parts = new Map<string, string[]>();
  for (const ref of from) {
    const [place, field] = ref.split(".");
    const name =
      place === "input"
        ? "调用参数"
        : place === "self"
          ? "自己的"
          : actionName(place) === place
            ? agentName(place) === place
              ? place
              : agentName(place) + "回执"
            : actionName(place) + "结果";
    parts.set(name, [...(parts.get(name) ?? []), fieldName(field)]);
  }
  return [...parts]
    .map(
      ([name, fields]) =>
        `${name}${name === "自己的" ? "" : "的"}${fields.join("、")}`,
    )
    .join("，");
}

export function upstream({ accepts }: Action) {
  if (!accepts?.length) return "不需要上游";
  return accepts
    .map(
      (a) =>
        actionName(a.action) +
        (a.outcome === "failure" ? "失败时" : a.many ? "，可以有多份" : ""),
    )
    .join("；");
}

export async function digest(text: string) {
  const bytes = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(text),
  );
  return Array.from(new Uint8Array(bytes), (b) =>
    b.toString(16).padStart(2, "0"),
  ).join("");
}
export const contract = (agent: Agent) =>
  JSON.stringify({ agentId: agent.agentId, actions: agent.actions }, null, 2);

/** Relabel where the last field comes from, or the action kind when there are no fields. */
export function altered(agent: Agent): Agent {
  const copy = structuredClone(agent);
  const action = Object.values(copy.actions).at(-1);
  if (!action) return copy;
  const field = Object.values(action.output).at(-1);
  if (field)
    field.origin = field.origin === "generated" ? "copied" : "generated";
  else action.kind = "execute";
  return copy;
}
