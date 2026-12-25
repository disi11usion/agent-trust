import type { Evidence, View } from "../../../shared/src/model";
import { demo } from "../../../shared/src/plugin";
import { actionName, agentName, headline } from "../../../shared/src/words";

export type Step = {
  event: Evidence;
  actor: string;
  text: string;
  // The graph node this step belongs to.
  node?: string;
  bad: boolean;
};
export const YOU = "you";

export const drifted = (e: Evidence) =>
  !!e.lineage?.some((f) => f.state === "PARAMETER_DRIFT") ||
  !!e.differences?.length;

/** Registrations and acknowledgements stay in the call table. */
export function steps(view: View): Step[] {
  return view.events.flatMap((event) => {
    const step = (text: string, node?: string, actor = event.agentId) => [
      { event, actor: agentName(actor), text, node, bad: drifted(event) },
    ];
    switch (event.eventType) {
      case "AUTHORIZE":
        return step("确认授权", YOU, "USER");
      case "RECONFIRM":
        return step("确认了这一笔申请", YOU, "USER");
      case "REVOKE":
        return step("撤销授权", YOU, "USER");
      case "VERDICT": {
        const result = view.events.find(
          (e) => e.content && e.attemptId === event.attemptId,
        );
        const trusted = event.output.value === "TRUSTED";
        return step(
          "查询调用链追溯结论，" + (trusted ? "结果可信" : "没有得到可信结论"),
          result?.id,
        );
      }
    }
    if (!event.content) return [];
    return step(
      demo?.tell(event, view) ??
        `${actionName(event.action)}，${headline(event) ?? "上报了结果"}`,
      event.id,
    );
  });
}
