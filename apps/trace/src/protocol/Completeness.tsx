import { type Evidence, type View } from "../../../shared/src/model";
import { State, Tag } from "../../../shared/src/Raw";
import {
  actionName,
  agentName,
  callState,
  fieldName,
  headline,
  valueText,
} from "../../../shared/src/words";

/** What the caller registered, what the callee signed, and what the caller confirmed. */
export function Calls({ view }: { view: View }) {
  const reply = (call: Evidence, test: (e: Evidence) => boolean) =>
    view.events.find((e) => e.attemptId === call.attemptId && test(e));
  return (
    <div className="scroll" tabIndex={0} role="group" aria-label="调用核对表">
      <table className="calls">
        <thead>
          <tr>
            <th>调用</th>
            <th>登记</th>
            <th>结果</th>
            <th>确认</th>
            <th>状态</th>
          </tr>
        </thead>
        <tbody>
          {view.events
            .filter((e) => e.eventType === "ACCEPT")
            .map((call) => {
              const result = reply(call, (e) => !!e.content);
              const ack = reply(call, (e) => e.eventType === "ACK");
              const receipt = result?.eventType === "EXEC_RESULT";
              // Tell repeated calls to one agent apart by what came back.
              const repeated = view.events.some(
                (e) =>
                  e.eventType === "ACCEPT" &&
                  e !== call &&
                  e.callee === call.callee,
              );
              return (
                <tr key={call.id}>
                  <td>
                    {agentName(call.callee ?? "")}
                    {receipt
                      ? " " + actionName(call.action)
                      : repeated && result && " " + headline(result)}
                  </td>
                  <td>#{call.eventNo}</td>
                  <td>
                    {result ? "#" + result.eventNo : "没有"}
                    {result?.eventType === "FAILURE" && " 失败"}
                  </td>
                  <td>
                    {ack ? "#" + ack.eventNo : receipt ? "看回执" : "没有"}
                  </td>
                  <td>
                    <State
                      code={call.state ?? ""}
                      state={callState(call.state)}
                    />
                  </td>
                </tr>
              );
            })}
        </tbody>
      </table>
    </div>
  );
}

export function Gaps({ view }: { view: View }) {
  const confirmed = new Set(
    view.events
      .filter((e) => e.eventType === "ACCEPT" && e.state === "MATCHED")
      .map((e) => e.attemptId),
  );
  const failed = view.events.filter(
    (e) => e.eventType === "FAILURE" && confirmed.has(e.attemptId),
  );
  const members = new Set(view.events.map((e) => e.id));
  const outputs = new Set(
    view.fieldGraph.nodes
      .filter((n) => members.has(n.eventId))
      .map((n) => n.id),
  );
  const missing = view.fieldGraph.issues.filter(
    (i) => outputs.has(i.target) && i.reason === "MISSING_TRANSFER",
  );
  if (view.gaps.length || missing.length)
    return (
      <p>
        {!!view.gaps.length && (
          <b>有 {view.gaps.length} 次调用缺少结果、确认或回执，或记录冲突。</b>
        )}
        {!!missing.length && (
          <b>
            本版有 {missing.length}{" "}
            处字段转交记录缺失。各执行点的缺口请查看对应调用链。
          </b>
        )}
      </p>
    );
  return (
    <p>
      <b>当前授权下没有待核对的调用。</b>
      {failed.length > 0 &&
        `${[...new Set(failed.map((e) => agentName(e.agentId)))].join("、")}已签名上报失败，调用方已确认，不计为证据缺口。`}
    </p>
  );
}

/** Differences the platform lists without judging them. */
export function Notices({ view }: { view: View }) {
  const names = (ids: string[]) => ids.map(agentName).join("、");
  const rows: [id: string, title: string, text: string, label: string][] = [];
  for (const event of view.events) {
    const who = agentName(event.agentId);
    if (event.differences?.length) {
      rows.push([
        event.id,
        who + "转交时改了内容",
        event.differences
          .map(
            (d) =>
              `${fieldName(d.field)} ${valueText(d.field, d.expected)}，变成 ${valueText(d.field, d.actual)}`,
          )
          .join("，"),
        "转交偏移",
      ]);
    } else if (event.eventType === "FAILURE") {
      rows.push([
        event.id,
        `${who} ${headline(event) ?? ""}`,
        "已签名的失败",
        "失败",
      ]);
    } else if (view.unused.includes(event.id)) {
      rows.push([
        event.id,
        `${who} ${headline(event) ?? ""}`,
        "拿到了，后面没有人用它",
        "未引用",
      ]);
    } else if (event.sourceType === "EXTERNAL_UNTRUSTED" && event.content) {
      rows.push([
        event.id,
        who + "接触了外部文字",
        "来源标记为不可信",
        "外部文字",
      ]);
    }
  }
  if (view.missingAgents.length)
    rows.push([
      "missing",
      names(view.missingAgents),
      "计划里有，实际没有调用",
      "未调用",
    ]);
  if (view.extraAgents.length)
    rows.push([
      "extra",
      names(view.extraAgents),
      "计划里没有，实际调用了",
      "计划外",
    ]);
  if (!rows.length) return <p>计划中的调用都发生了，拿到的结果也都用上了。</p>;
  return (
    <>
      <ul className="checks">
        {rows.map(([id, title, text, label]) => {
          const event = view.events.find((e) => e.id === id);
          return (
            <li key={id}>
              <span>
                {title}
                <small>
                  {event && `#${event.eventNo}，`}
                  {text}
                </small>
              </span>
              <Tag tone="wait" label={label} />
            </li>
          );
        })}
      </ul>
      <p className="muted">
        证据链平台只列出事实。它们重不重要，由使用证据的人决定。
      </p>
    </>
  );
}
