import { Button } from "@heroui/react";
import { useRef, useState } from "react";
import { Link } from "react-router";
import { cases } from "../cases/cases";
import { capabilities, comparisons, guesses, roles } from "./content";

const REQUEST = `action       CREATE_ORDER
merchantId   A
payee        A
productId    KB-1 × 1
amountMinor  48600   (486 元)
currency     CNY`;

export function Home() {
  const [guessed, guess] = useState(false);
  const runs = useRef<HTMLHeadingElement>(null);
  return (
    <>
      <section className="hero">
        <div className="site-wrap">
          <div>
            <h1 tabIndex={-1}>
              <span>智能体替你提交了订单，</span>
              <span>它是怎么来的？</span>
            </h1>
            <p>
              几个 AI 智能体分头询价、比价，最后提交了这份申请。AgentTrust
              不替它们做决定，只保存每一步的证据，让事后查得清楚。
            </p>
          </div>
          <div className="slip" aria-live="polite">
            <h2>商户收到的申请</h2>
            <pre>{REQUEST}</pre>
            {guessed ? (
              <>
                <p>
                  <b>有可能，但只看申请无法确定。</b>
                  <br />
                  三种情况提交的申请一字不差，每一种都可以现场运行。
                </p>
                <div className="button-row">
                  <Button
                    autoFocus
                    onPress={() => {
                      runs.current?.scrollIntoView();
                      runs.current?.focus({ preventScroll: true });
                    }}
                  >
                    看三种经过
                  </Button>
                  <Button variant="outline" onPress={() => guess(false)}>
                    重新猜
                  </Button>
                </div>
              </>
            ) : (
              <>
                <p>
                  <b>猜一猜，它背后发生了什么？</b>
                </p>
                <div className="button-row">
                  {guesses.map(({ key, label }) => (
                    <Button
                      key={key}
                      variant="outline"
                      onPress={() => guess(true)}
                    >
                      {label}
                    </Button>
                  ))}
                </div>
              </>
            )}
          </div>
        </div>
      </section>
      <section className="site-wrap band">
        <h2 ref={runs} tabIndex={-1}>
          同一份申请，三种经过
        </h2>
        <p className="muted">
          申请内容相同，差别只留在过程证据里。下面是内置模拟商户的价格，点开后会现场运行一次。
        </p>
        <div className="columns">
          {guesses.map(({ key, quotes }) => (
            <article className="panel" key={key}>
              <h3>{cases[key].name}</h3>
              {quotes.map((q) => (
                <div
                  key={q.merchant}
                  className={`quote ${q.unused ? "unused" : ""} ${q.merchant === "A" ? "chosen" : ""}`}
                >
                  <span>{q.merchant} 家</span>
                  <i style={{ width: `${(q.price ?? 150) / 5}%` }} />
                  <b>{q.price ? `${q.price} 元` : "没有"}</b>
                  <small>{q.note}</small>
                </div>
              ))}
              <p className="last">
                <span className={`tag ${key === "normal" ? "good" : "bad"}`}>
                  {cases[key].title}
                </span>
              </p>
              <Link to={"/cases/" + key}>运行并查看经过</Link>
            </article>
          ))}
        </div>
      </section>
      <section className="band tinted">
        <div className="site-wrap">
          <h2>谁负责什么</h2>
          <p className="muted">
            平台只管证据。它不安排任务，也不下单、不付款。
          </p>
          <div className="columns">
            {roles.map((r, i) => (
              <article key={r.name} className={i === 1 ? "panel own" : "panel"}>
                <h3>{r.name}</h3>
                <b>{r.duty}</b>
                <ul>
                  {r.items.map((item) => (
                    <li key={item}>{item}</li>
                  ))}
                </ul>
              </article>
            ))}
          </div>
        </div>
      </section>
      <Capabilities />
      <section className="band tinted">
        <div className="site-wrap">
          <h2>为什么普通日志不够</h2>
          <table className="compare">
            <thead>
              <tr>
                <th>你熟悉的</th>
                <th>智能体系统里</th>
                <th>对取证的影响</th>
              </tr>
            </thead>
            <tbody>
              {comparisons.map(([known, here, effect]) => (
                <tr key={here}>
                  <td>{known}</td>
                  <td>{here}</td>
                  <td>{effect}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="muted">
            本项目的智能体是按固定规则运行的模拟程序，没有接入真实大模型，所以每种异常都能稳定复现。
          </p>
        </div>
      </section>
    </>
  );
}

function Capabilities() {
  const [open, setOpen] = useState(0);
  return (
    <section className="site-wrap band">
      <h2>平台做的六件事</h2>
      <div className="capabilities" role="group" aria-label="平台能力">
        {capabilities.map((c, i) => (
          <button
            key={c.name}
            aria-pressed={open === i}
            onClick={() => setOpen(i)}
          >
            <b>{c.name}</b>
            <small>{c.brief}</small>
          </button>
        ))}
      </div>
      <div className="halves" aria-live="polite">
        <p>{capabilities[open].text}</p>
        <pre>{capabilities[open].code}</pre>
      </div>
    </section>
  );
}
