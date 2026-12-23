import { Button, Spinner, Tabs } from "@heroui/react";
import { useState } from "react";
import { Navigate, useLocation, useParams } from "react-router";
import type { Graph } from "../../lib/model";
import { cases, isCase, type CaseKey } from "./cases";
import { Completeness } from "./Completeness";
import { Playback } from "./Playback";
import { Trust } from "./Trust";
import { useCase } from "./useCase";

const questions = {
  story: "发生了什么",
  evidence: "证据全不全",
  trust: "结论可不可信",
};
type Question = keyof typeof questions;

export function CasePage() {
  const { key, id } = useParams();
  if (!isCase(key)) return <Navigate to="/cases" replace />;
  return <Case key={key} name={key} id={id} />;
}

function Case({ name, id }: { name: CaseKey; id?: string }) {
  const state = useCase(name, id);
  const { graph, error, start } = state;
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1}>{cases[name].name}</h1>
      {error && (
        <div className="notice button-row" data-tone="bad" role="alert">
          <span>{error.message}</span>
          <Button size="sm" variant="outline" onPress={state.refresh}>
            重试
          </Button>
        </div>
      )}
      {!id ? (
        <Consent
          name={name}
          busy={start.isPending}
          start={() => start.mutate()}
        />
      ) : graph ? (
        <Review key={id} name={name} id={id} graph={graph} state={state} />
      ) : error ? (
        <Consent
          name={name}
          busy={start.isPending}
          start={() => start.mutate()}
        />
      ) : (
        <Spinner aria-label="读取证据" />
      )}
    </div>
  );
}

function Consent({
  name,
  busy,
  start,
}: {
  name: CaseKey;
  busy: boolean;
  start: () => void;
}) {
  return (
    <section className="panel consent">
      <p>{cases[name].tease}</p>
      <h2>你将授权智能体做这件事</h2>
      <p>比较三家商户，买最低价的同款机械键盘，预算 500 元。</p>
      <ul>
        <li>可以查询报价、比价、下单，并提出付款申请</li>
        <li>付款需要你再确认一次</li>
        <li>全程模拟，不会产生真实订单和扣款</li>
      </ul>
      <Button size="lg" isPending={busy} onPress={start}>
        授权并运行
      </Button>
    </section>
  );
}

function Review({
  name,
  id,
  graph,
  state,
}: {
  name: CaseKey;
  id: string;
  graph: Graph;
  state: ReturnType<typeof useCase>;
}) {
  const [open, setOpen] = useState<Question>("story");
  const fresh = useLocation().state?.play === true;
  const next = (to: Question) => (
    <Button
      variant={to === "evidence" ? "outline" : "primary"}
      isDisabled={state.running}
      onPress={() => {
        setOpen(to);
        window.scrollTo(0, 0);
      }}
    >
      {questions[to]}
    </Button>
  );
  // Completeness and trust can only be judged once the orchestrator has stopped.
  return (
    <Tabs
      className="questions"
      variant="secondary"
      selectedKey={open}
      onSelectionChange={(k) => setOpen(k as Question)}
    >
      <Tabs.ListContainer>
        <Tabs.List aria-label="三个问题">
          {Object.entries(questions).map(([key, text]) => (
            <Tabs.Tab
              key={key}
              id={key}
              isDisabled={state.running && key !== "story"}
            >
              {text}
              <Tabs.Indicator />
            </Tabs.Tab>
          ))}
        </Tabs.List>
      </Tabs.ListContainer>
      <Tabs.Panel id="story">
        <Playback
          graph={graph}
          fresh={fresh}
          running={state.running}
          payment={!!state.payment}
          paying={state.pay.isPending}
          pay={state.pay.mutateAsync}
          next={next("evidence")}
        />
      </Tabs.Panel>
      <Tabs.Panel id="evidence">
        <Completeness id={id} graph={graph} next={next("trust")} />
      </Tabs.Panel>
      <Tabs.Panel id="trust">
        <Trust name={name} id={id} graph={graph} />
      </Tabs.Panel>
    </Tabs>
  );
}
