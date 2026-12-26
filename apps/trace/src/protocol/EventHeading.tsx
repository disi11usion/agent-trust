import type { Evidence } from "../../../shared/src/model";
import { EventIcon } from "./EventIcon";
import { caption, eventTitle } from "./ExecutionPoints";
import { typeText } from "./Evidence";

export function EventHeading({
  event: e,
  kind,
  role,
  visible,
  pick,
}: {
  event: Evidence;
  kind?: string;
  role: string;
  visible: Evidence[];
  pick: (id: string) => void;
}) {
  const title = eventTitle(e);
  return (
    <div className="event-title">
      <EventIcon event={e} kind={kind} />
      <div>
        <b>{title}</b>
        <small>
          #{e.eventNo} ·{" "}
          {title === typeText(e.eventType) ? role : typeText(e.eventType)}
        </small>
      </div>
      <label className="event-picker">
        查看事件
        <select
          aria-label="查看事件"
          value={e.id}
          onChange={(ev) => pick(ev.target.value)}
        >
          {visible.map((x) => (
            <option key={x.id} value={x.id}>
              {caption(x)}
            </option>
          ))}
        </select>
      </label>
    </div>
  );
}
