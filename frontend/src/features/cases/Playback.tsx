import { Button, Spinner } from "@heroui/react";
import { lazy, Suspense, type ReactNode } from "react";
import type { Graph } from "../../lib/model";
import { EventRecord } from "./EventRecord";
import { story } from "./story";
import { usePlayback } from "./usePlayback";

const StoryFlow = lazy(() => import("./StoryFlow"));

export function Playback({
  graph,
  fresh,
  running,
  payment,
  paying,
  pay,
  next,
}: {
  graph: Graph;
  fresh: boolean;
  running: boolean;
  payment: boolean;
  paying: boolean;
  pay: () => Promise<void>;
  next: ReactNode;
}) {
  const steps = story(graph);
  const { current, playing, atEnd, move, toggle, resume } = usePlayback(
    steps.length,
    running,
    fresh,
  );
  const step = steps[current];
  if (!step) return <Spinner aria-label="等待第一条证据" />;
  return (
    <div className="halves playback">
      <section className="panel" aria-label="调用图">
        <Suspense fallback={<Spinner aria-label="加载调用图" />}>
          <StoryFlow steps={steps} current={current} select={move} />
        </Suspense>
      </section>
      <section className="panel">
        <div className="button-row">
          <Button variant={atEnd ? "outline" : "primary"} onPress={toggle}>
            {playing ? "暂停" : atEnd ? "重放" : "播放"}
          </Button>
          <Button
            variant="outline"
            isDisabled={current === 0}
            onPress={() => move(current - 1)}
          >
            上一步
          </Button>
          <Button
            variant="outline"
            isDisabled={atEnd}
            onPress={() => move(current + 1)}
          >
            下一步
          </Button>
        </div>
        <ol className="log" aria-label="经过">
          {steps.map((s, i) => (
            <li
              key={s.event.id}
              aria-current={i === current ? "step" : undefined}
              aria-hidden={i > current}
              className={`${i > current ? "future" : ""} ${s.bad && i <= current ? "bad" : ""}`}
            >
              <b>{s.actor}</b>
              <span>{s.text}</span>
            </li>
          ))}
        </ol>
        {running && atEnd && (
          <p className="callout" role="status">
            智能体正在运行，新的证据会接着出现。
          </p>
        )}
        {payment && atEnd && !running && (
          <div className="callout">
            <p>订单已经成立，付款申请也通过了核验。要不要付，由你决定。</p>
            <Button
              isPending={paying}
              onPress={() => void pay().then(resume, () => {})}
            >
              确认模拟付款
            </Button>
          </div>
        )}
        <p className="callout">
          平台不做以上决定，只留证和回答查询。到这一步已有{" "}
          <b>{step.event.eventNo}</b> 条证据，本次共 {graph.events.length} 条。
        </p>
        <details open>
          <summary>这一步留下的证据</summary>
          <EventRecord event={step.event} graph={graph} />
        </details>
        {next}
      </section>
    </div>
  );
}
