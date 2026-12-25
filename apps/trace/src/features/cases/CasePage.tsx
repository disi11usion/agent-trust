import { Button } from "@heroui/react";
import { useRef, useState } from "react";
import { Link, Navigate, useParams } from "react-router";
import { Audit, Calls, Gaps, Notices } from "../../protocol/Completeness";
import { Conclusions } from "../../../../shared/src/Conclusions";
import { Consent } from "../../../../shared/src/Consent";
import { Trail } from "../../protocol/Fields";
import type { View } from "../../../../shared/src/model";
import { useAgents, useTask } from "../../protocol/useTask";
import { CaseCards } from "./CaseList";
import { Playback } from "./Playback";
import { cases, isCase, type CaseKey } from "../../../../shared/src/cases";

const titles = ["你同意了什么", "发生了什么", "证据全不全", "能下什么结论"];

export function CasePage() {
  const { key, id } = useParams();
  if (!isCase(key)) return <Navigate to="/cases" replace />;
  // A new run starts from the first step again.
  return <Case key={key + id} name={key} id={id} />;
}

function Case({ name, id }: { name: CaseKey; id?: string }) {
  const { name: title } = cases[name];

  const agents = useAgents().data ?? [];
  const task = useTask(id);
  const { view, error } = task;
  const authorized = !!view?.version;
  const [picked, pick] = useState<number>();
  // Only a run confirmed on this page plays by itself. A reopened one shows its end.
  const [fresh, start] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const step = authorized ? (picked ?? 1) : 0;
  function open(index: number) {
    if (index !== 1) start(false);
    pick(index);
    window.scrollTo(0, 0);
    heading.current?.focus({ preventScroll: true });
  }
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1} ref={heading}>
        {title}
      </h1>
      <nav className="steps" aria-label="步骤">
        {titles.map((text, i) => (
          <button
            key={text}
            aria-current={i === step ? "step" : undefined}
            disabled={!authorized && i > 0}
            onClick={() => open(i)}
          >
            {text}
          </button>
        ))}
      </nav>
      {error && (
        <p role="alert" className="notice" data-tone="bad">
          {error}
        </p>
      )}
      {!id ? (
        <a href={"/app?case=" + name}>去业务端运行这个案例</a>
      ) : !view ? null : step === 0 ? (
        authorized ? (
          <Consent
            view={view}
            agents={agents}
            busy={false}
            done
            confirm={() => {}}
          />
        ) : (
          <a href={"/app/" + id}>去业务端确认授权</a>
        )
      ) : step === 1 ? (
        <Playback
          view={view}
          agents={agents}

          fresh={fresh}
          next={() => open(2)}
        />
      ) : step === 2 ? (
        <Complete view={view} next={() => open(3)} />
      ) : (
        <Conclude view={view} except={name} />
      )}
    </div>
  );
}

function Complete({ view, next }: { view: View; next: () => void }) {
  return (
    <>
      <div className="halves">
        <section className="panel">
          <h2>每次调用，三方说法对得上吗</h2>
          <p className="muted">
            编排方登记，对方签名上报，编排方确认收到。数字是证据编号。
          </p>
          <Calls view={view} />
        </section>
        <div className="stack">
          <section className="panel">
            <h2>证据缺口</h2>
            <Gaps view={view} />
          </section>
          <section className="panel">
            <h2>值得留意，但不算缺口</h2>
            <Notices view={view} />
          </section>
          <section className="panel">
            <h2>和执行方的账本对账</h2>
            <Audit view={view} />
          </section>
        </div>
      </div>
      <Button onPress={next}>能下什么结论</Button>
    </>
  );
}

function Conclude({ view, except }: { view: View; except: CaseKey }) {
  return (
    <>
      <Conclusions view={view} />
      <p className="callout">
        <b>结论说明什么？</b>
        追溯结论只说明过程有据可查、没有越权。证据链平台对业务不做任何判断，只把相关证据列出来，选得好不好由使用证据的人决定。
      </p>
      <Trail view={view} />
      <p>
        <Link to={"/trace/" + view.taskId}>在追溯台查看全部证据</Link>
      </p>
      <h2>再看一个案例</h2>
      <CaseCards except={except} />
    </>
  );
}
