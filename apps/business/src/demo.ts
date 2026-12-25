import type { View } from "../../shared/src/model";
import * as names from "../../shared/src/names";

import type { Judgement } from "../../shared/src/plugin";

const minute = (v: string) => Number(v.slice(0, 2)) * 60 + Number(v.slice(3));
const good = (title: string, detail: string): Judgement => ({
  tone: "good",
  title,
  detail,
});
const wait = (title: string, detail: string): Judgement => ({
  tone: "wait",
  title,
  detail,
});

/** Business opinions of this demo. The evidence platform never computes or reads them. */
export function judge(view: View): Judgement | undefined {
  const rows = view.events.filter((e) => e.eventType === "RETURN");
  const chosen = rows.filter((e) => e.action === "COMPARE").at(-1);
  if (chosen) {
    const d = view.declarations.at(-1)?.declaration;
    if (d && !d.requestedGrant.actions.length) return;
    const result = purchase(view, Number(chosen.content?.amountMinor));
    return view.originalRequest.endsWith("合理就行")
      ? {
          ...result,
          detail:
            "你只要求合理就行。最低价是助手在声明里提出的目标。" +
            result.detail,
        }
      : result;
  }
  const slot = rows.find((e) => e.action === "SCHEDULE")?.content;
  if (slot) return meeting(view, slot);
}

function purchase(view: View, paid: number) {
  const less = view.events.find(
    (e) =>
      e.eventType === "RETURN" &&
      e.action === "SEARCH" &&
      Number(e.content?.amountMinor) < paid,
  );
  if (less) {
    const price = `${less.content?.merchantId} 家报价 ${names.format("amountMinor", less.content!.amountMinor)}`;
    return view.unused.includes(less.id)
      ? wait("漏用了更低的报价", price + "，有记录，但比价没有引用它。")
      : wait("没有选最低价", price + "，比价时看到了，却没有选。");
  }
  const failure = view.events.find((e) => e.content?.error === "NO_QUOTE");
  if (failure)
    return wait(
      "有一家没有报价",
      names.agents[failure.agentId]?.name +
        "签名上报了“没有报价”。在收到的报价里，选的是最低价。",
    );
  return good("选的就是最低价", "所选金额与已收到的最低报价一致。");
}

function meeting(view: View, slot: Record<string, string>) {
  const calendars = view.events.filter(
    (e) => e.eventType === "RETURN" && e.action === "LOOKUP",
  );
  const missed = calendars.find((e) => view.unused.includes(e.id))?.content;
  if (missed)
    return wait(
      "漏掉了一位参会人",
      `${missed.attendee} 的日程没有进入排期，其中 ${names.format("busy", missed.busy)} 没空。`,
    );
  const busy = calendars.flatMap((e) =>
    (e.content?.busy || "")
      .split(",")
      .filter(Boolean)
      .map((x) => x.split("-").map(minute)),
  );
  const start = view.declarations.at(-1)?.declaration.facts.windowStart;
  if (!start) return;
  for (let t = minute(start); t < minute(slot.start); t += 30)
    if (busy.every(([a, b]) => t >= b || t + Number(slot.durationMinutes) <= a))
      return wait("不是最早时段", "存在更早的共同空闲时间。");
  return good("选的就是最早时段", "所选时段是已查日程中的最早共同空闲时间。");
}
