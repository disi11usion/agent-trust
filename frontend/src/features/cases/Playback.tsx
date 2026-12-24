import { Button } from "@heroui/react";
import { useEffect, useRef } from "react";
import { Pending } from "../../protocol/Conclusions";
import { EvidenceRecord } from "../../protocol/Evidence";
import { Graph } from "../../protocol/Graph";
import type { Agent, View } from "../../protocol/model";
import { steps } from "../../protocol/story";
import type { Task } from "../../protocol/useTask";
import { usePlayback } from "./usePlayback";

export function Playback({
  view,
  agents,
  task,
  fresh,
  next,
}: {
  view: View;
  agents: Agent[];
  task: Task;
  fresh: boolean;
  next: () => void;
}) {
  const all = steps(view);
  const running = view.state === "RUNNING" || view.state === "PENDING";
  const play = usePlayback(all.length, running, fresh);
  const { current, playing, atEnd } = play;
  const log = useRef<HTMLOListElement>(null);
  const step = all[current];
  useEffect(() => {
    // Keep the current sentence visible inside the log without moving the page.
    const row = log.current?.children[current] as HTMLElement | undefined;
    if (row && log.current)
      log.current.scrollTop = row.offsetTop - log.current.clientHeight / 2;
  }, [current]);
  if (!step) return <p>正在等待第一条证据…</p>;
  const seen = new Set(all.slice(0, current + 1).map((s) => s.node));
  const hidden = new Set(
    all.flatMap((s) => (s.node && !seen.has(s.node) ? [s.node] : [])),
  );
  return (
    <div className="halves">
      <section className="panel" aria-label="调用图">
        <Graph
          view={view}
          agents={agents}
          current={step.node}
          hidden={hidden}
          select={(node) => {
            const index = all.findLastIndex((s) => s.node === node);
            if (index >= 0) play.move(index);
          }}
        />
      </section>
      <section className="panel" aria-label="经过">
        <div className="button-row">
          <Button variant={atEnd ? "outline" : "primary"} onPress={play.toggle}>
            {playing ? "暂停" : atEnd ? "重放" : "播放"}
          </Button>
          <Button
            variant="outline"
            isDisabled={!current}
            onPress={() => play.move(current - 1)}
          >
            上一步
          </Button>
          <Button
            variant="outline"
            isDisabled={atEnd}
            onPress={() => play.move(current + 1)}
          >
            下一步
          </Button>
        </div>
        <ol className="log" ref={log}>
          {all.map((s, i) => (
            <li
              key={s.event.id}
              className={`${i > current ? "future" : ""} ${s.bad ? "bad" : ""}`}
              aria-current={i === current ? "step" : undefined}
              aria-hidden={i > current || undefined}
            >
              <b>{s.actor}</b>
              <span>{s.text}</span>
            </li>
          ))}
        </ol>
        {running && <p role="status">还在运行，新的证据会接着出现。</p>}
        {atEnd && !running && (
          <Pending
            view={view}
            busy={task.busy}
            again={async (p) => {
              if (await task.again(p)) play.resume();
            }}
          />
        )}
        <details open>
          <summary>这一步留下的证据</summary>
          <EvidenceRecord view={view} event={step.event} />
        </details>
        <Button variant="outline" onPress={next}>
          证据全不全
        </Button>
      </section>
    </div>
  );
}
