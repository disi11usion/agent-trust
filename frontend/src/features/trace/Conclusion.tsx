import { CheckCircle2, CircleAlert, Clock3, Info } from "lucide-react";
import type { Event } from "../../lib/model";
import type { Outcome } from "../../lib/outcome";

const icons = {
  good: CheckCircle2,
  bad: CircleAlert,
  wait: Clock3,
  neutral: Info,
};

/** The first thing to read on a task: what happened, why, and where to look. */
export function Conclusion({
  outcome,
  deviation,
  select,
}: {
  outcome: Outcome;
  deviation?: Event;
  select: (id: string) => void;
}) {
  const { tone, title, detail, codes } = outcome;
  const Icon = icons[tone];
  return (
    <section
      className="conclusion"
      data-tone={tone}
      aria-label="任务结论"
      aria-live="polite"
    >
      <Icon size={22} aria-hidden="true" />
      <div>
        <h3>{title}</h3>
        <p>{detail}</p>
        {(codes.length > 0 || deviation) && (
          <p className="codes">
            {codes.map((code) => (
              <code key={code}>{code}</code>
            ))}
            {deviation && (
              <button className="link" onClick={() => select(deviation.id)}>
                首次偏移 #{deviation.eventNo} {deviation.agentId}
              </button>
            )}
          </p>
        )}
      </div>
    </section>
  );
}
