import { useEffect, useRef } from "react";
import { Button } from "@heroui/react";
import { ChevronLeft, ChevronRight, Activity } from "lucide-react";
import type { Event } from "../../lib/model";
import { actorIcon } from "./actors";

export function Timeline({
  events,
  selected,
  select,
}: {
  events: Event[];
  selected?: string;
  select: (id: string) => void;
}) {
  const rail = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const container = rail.current;
    const button = container?.querySelector<HTMLButtonElement>(
      '[aria-pressed="true"]',
    );
    if (button && container)
      container.scrollLeft =
        button.offsetLeft - (container.clientWidth - button.offsetWidth) / 2;
  }, [selected]);
  function scroll(direction: number) {
    const container = rail.current;
    if (container)
      container.scrollBy({ left: direction * container.clientWidth * 0.8 });
  }
  return (
    <footer className="timeline">
      <div className="timeline-heading">
        <h3>
          <Activity size={16} />
          事件时间线 <output>{events.length}</output>
        </h3>
        <Button
          isIconOnly
          variant="ghost"
          size="sm"
          aria-label="向前滚动时间线"
          onPress={() => scroll(-1)}
        >
          <ChevronLeft size={16} />
        </Button>
        <Button
          isIconOnly
          variant="ghost"
          size="sm"
          aria-label="向后滚动时间线"
          onPress={() => scroll(1)}
        >
          <ChevronRight size={16} />
        </Button>
      </div>
      <div ref={rail} className="rail">
        {events.map((e) => {
          const Icon = actorIcon(e.agentId);
          return (
            <button
              key={e.id}
              aria-pressed={selected === e.id}
              onClick={() => select(e.id)}
            >
              <small>
                #{e.eventNo}　{e.output.error ?? e.eventType}
              </small>
              <span>
                <Icon size={14} />
                {e.agentId}
              </span>
            </button>
          );
        })}
      </div>
    </footer>
  );
}
