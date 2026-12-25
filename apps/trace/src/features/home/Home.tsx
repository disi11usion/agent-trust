import { Button } from "@heroui/react";
import { useRef, useState } from "react";
import { Link } from "react-router";
import { cases } from "../../../../shared/src/cases";
import { comparisons, facts, findings, guesses, journey } from "./content";
import { Tag } from "../../../../shared/src/Raw";
import { Rows } from "./Rows";

const request = [
  ["动作", "下单"],
  ["商户", "A 家"],
  ["商品", "机械键盘 × 1"],
  ["金额", "486 元"],
];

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
              是一个证据链平台。它不替智能体做决定，也不评价选得好不好，只保存每一步的证据，让任何人事后都能查清楚。
            </p>
          </div>
          <div className="slip" aria-live="polite">
            <div className="button-row">
              <a className="jump" href="/app">
                业务端 · 提交需求
              </a>
              <Link className="jump" to="/trace">
                追溯台 · 查看调用链
              </Link>
            </div>
            <h2>商户收到的申请</h2>
            <dl>
              {request.map(([name, value]) => (
                <div key={name}>
                  <dt>{name}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
            {guessed ? (
              <>
                <p>
                  <b>有可能，但只看申请无法确定。</b>
                  <br />
                  三种经过提交的申请一字不差，每一种都可以现场运行。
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
          三次的证据都完整，也都没有越权，所以调用链追溯结论相同。差别要从证据里看出来。下面是模拟商户的固定价格，点进去会现场运行。
        </p>
        <div className="columns">
          {guesses.map(({ key, quotes, opinion }) => (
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
              <ul className="checks last">
                <li>
                  <span>调用链追溯结论</span>
                  <Tag tone="good" label="可信" />
                </li>
                <li>
                  <span>演示判断</span>
                  <Tag
                    tone={key === "normal" ? "good" : "wait"}
                    label={opinion}
                  />
                </li>
              </ul>
              <Link to={"/cases/" + key}>运行并查看经过</Link>
            </article>
          ))}
        </div>
      </section>
      <section className="band tinted">
        <div className="site-wrap">
          <h2>证据链平台管什么，不管什么</h2>
          <p className="muted">
            证据链平台只追溯调用链，对业务不做任何判断。是否执行由商户自己决定。
          </p>
          <div className="halves even">
            <Rows title="追溯结论会指出" rows={findings} tone="bad" own />
            <Rows title="只列出事实，不评价" rows={facts} tone="neutral" />
          </div>
          <p className="after">
            <Link to="/rules">自己改条件，看追溯结论怎么变</Link>
          </p>
        </div>
      </section>
      <section className="site-wrap band">
        <h2>一次任务怎么走</h2>
        <ol className="journey">
          {journey.map(([name, text]) => (
            <li key={name}>
              <b>{name}</b>
              <span>{text}</span>
            </li>
          ))}
        </ol>
        <Link to="/agents">看看智能体的自我说明</Link>
      </section>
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
            演示用的智能体是按固定规则运行的模拟程序，没有接入真实大模型，所以每种情况都能稳定复现。
          </p>
        </div>
      </section>
    </>
  );
}
