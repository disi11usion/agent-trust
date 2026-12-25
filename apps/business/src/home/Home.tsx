import { ArrowRight, ChevronDown } from "lucide-react";
import { Link } from "react-router";
import { Comparison } from "./Comparison";
import { Illustration } from "./Illustration";
import "./home.css";

const questions = [
  [
    "这笔钱是谁同意付的？",
    <>
      打开订单里的调用链，查看付款申请所绑定的授权和再次确认。业务端的签名能证明它提交过这次确认，无法证明当时是谁在屏幕前操作。
    </>,
  ],
  [
    "486 元是怎么算出来的？",
    <>
      在追溯台点“金额”，沿字段来源找到商户签名的商品价、运费和优惠。示例中，450
      元加 40 元运费，再减 4 元优惠，得到 486
      元。平台记录智能体声明的计算依据，不验证公式。
    </>,
  ],
  [
    "为什么证据可信，助手却可能买贵了？",
    <>
      花 486 元在 500
      元预算内。如果关键证据完整、转交一致、授权有效，这笔付款仍可能通过核验。要判断有没有买贵，还得对照其他报价。
      <Link to="/rules">试试追溯规则</Link>
    </>,
  ],
  [
    "如果有人改了报价，能发现吗？",
    <>
      平台把每条事件和上一条记录的摘要连起来，再签名保存。事后改掉已记录的报价，复验时就能发现不一致。
      <Link to="/proof">打开防篡改演示</Link>
    </>,
  ],
] as const;

export function Home() {
  return (
    <div className="landing">
      <section className="intro-hero">
        <div className="intro-wrap">
          <div className="hero-copy">
            <p className="kicker">多智能体调用链追溯</p>
            <h1>
              助手花了 <em>486 元</em>，<br />
              买到最低价了吗？
            </h1>
            <p className="intro-text">
              你给助手 500 元预算，让它买一把最便宜的机械键盘。AgentTrust
              是独立的证据平台。沿着智能体的签名记录，你可以从收款回执查回每一份报价。
            </p>
            <div className="intro-actions">
              <Link className="intro-action" to="/app#standard">
                开始模拟采购
                <ArrowRight size={19} />
              </Link>
              <a className="intro-link" href="#compare">
                先看比价示例
                <ChevronDown size={18} />
              </a>
            </div>
          </div>
          <Illustration />
        </div>
      </section>
      <Comparison />
      <section className="learn">
        <div className="intro-wrap">
          <div>
            <h2>如何核对一次付款？</h2>
            <p>你可以在付款前查看申请，也可以在付款后从商户回执开始追溯。</p>
          </div>
          <div>
            {questions.map(([q, a], i) => (
              <details key={q} open={i === 0}>
                <summary>
                  {q}
                  <ChevronDown size={20} />
                </summary>
                <p>{a}</p>
              </details>
            ))}
          </div>
        </div>
      </section>
      <footer>
        <div className="intro-wrap">
          <strong>AgentTrust</strong>
          <p>演示任务保留 24 小时。请在同一浏览器中查看订单和调用链。</p>
        </div>
      </footer>
    </div>
  );
}
