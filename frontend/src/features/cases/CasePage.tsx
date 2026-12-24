import { Button } from "@heroui/react";
import { useRef, useState } from "react";
import { Link, Navigate, useNavigate, useParams } from "react-router";
import { Audit, Calls, Gaps, Notices } from "../../protocol/Completeness";
import { Conclusions } from "../../protocol/Conclusions";
import { Consent } from "../../protocol/Consent";
import { Trail } from "../../protocol/Fields";
import type { View } from "../../protocol/model";
import { useAgents, useTask } from "../../protocol/useTask";
import { CaseCards } from "./CaseList";
import { Playback } from "./Playback";
import { cases, isCase, type CaseKey } from "./cases";

const titles = ["你同意了什么", "发生了什么", "证据全不全", "能下什么结论"];

export function CasePage() {
  const { key, id } = useParams();
  if (!isCase(key)) return <Navigate to="/cases" replace />;
  // A new run starts from the first step again.
  return <Case key={key + id} name={key} id={id} />;
}

function Case({ name, id }: { name: CaseKey; id?: string }) {
  const { request, scenario, name: title } = cases[name];
  const navigate = useNavigate();
  const agents = useAgents().data ?? [];
  const task = useTask(id);
  const { view, busy, error } = task;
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
        <Ask
          request={request}
          busy={busy}
          submit={() =>
            task.ask(request, ({ taskId }) =>
              navigate(`/cases/${name}/${taskId}`),
            )
          }
        />
      ) : !view ? null : step === 0 ? (
        <Consent
          view={view}
          agents={agents}
          busy={busy}
          done={authorized}
          confirm={async () => {
            // Set first: the replay appears as soon as the refreshed view arrives.
            start(true);
            if (await task.confirm(scenario)) open(1);
          }}
        />
      ) : step === 1 ? (
        <Playback
          view={view}
          agents={agents}
          task={task}
          fresh={fresh}
          next={() => open(2)}
        />
      ) : step === 2 ? (
        <Complete view={view} next={() => open(3)} />
      ) : (
        <Conclude view={view} except={name} />
      )}
      {busy && <p role="status">正在提交…</p>}
    </div>
  );
}

function Ask({
  request,
  busy,
  submit,
}: {
  request: string;
  busy: boolean;
  submit: () => void;
}) {
  return (
    <section className="panel ask">
      <h2>你的原话</h2>
      <p className="say">{request}</p>
      <p>
        证据链平台先原样保存这句话，再交给入口智能体。它会说明自己怎么理解、想要哪些权限，由你决定同不同意。
      </p>
      <Button isDisabled={busy} onPress={submit}>
        交给入口智能体
      </Button>
    </section>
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
        <b>为什么要分成两栏？</b>
        追溯结论只说明过程有据可查、没有越权。证据链平台对业务不做任何判断，只把相关证据列出来，选得好不好由使用证据的人决定。
      </p>
      <Trail view={view} />
      <p>
        <Link to={"/workbench/" + view.taskId}>在工作台查看全部证据</Link>
      </p>
      <h2>再看一个案例</h2>
      <CaseCards except={except} />
    </>
  );
}
