import { Check, Minus, Info, ArrowRight } from "lucide-react";
import { useState, type KeyboardEvent } from "react";
import { Link } from "react-router";
import { examples } from "./scenarios";
import "./comparison.css";

export function Comparison() {
  const [index, setIndex] = useState(0);
  const sample = examples[index];
  function switchExample(event: KeyboardEvent<HTMLButtonElement>, i: number) {
    const count = examples.length;
    const next: Record<string, number> = {
      Home: 0,
      End: count - 1,
      ArrowLeft: (i + count - 1) % count,
      ArrowRight: (i + 1) % count,
    };
    if (!Object.hasOwn(next, event.key)) return;
    event.preventDefault();
    const target = next[event.key];
    const buttons =
      event.currentTarget.parentElement?.querySelectorAll("button");
    buttons?.[target]?.focus();
    setIndex(target);
  }
  return (
    <section
      className="intro-wrap"
      id="compare"
      aria-labelledby="compare-title"
    >
      <div className="section-top">
        <div>
          <h2 id="compare-title">一张回执，三种比价过程</h2>
          <p>切换示例，看看 B 家报了多少钱，助手有没有用上这份报价。</p>
        </div>
        <div className="scenario-switch" role="group" aria-label="选择比价示例">
          {examples.map((item, i) => (
            <button
              key={item.hash}
              aria-pressed={i === index}
              onClick={() => setIndex(i)}
              onKeyDown={(event) => switchExample(event, i)}
            >
              {item.label}
            </button>
          ))}
        </div>
      </div>
      <div className="comparison-result">
        <table aria-label="三家商户的报价和引用情况">
          <thead>
            <tr>
              {["商户", "到手价", "比价时", "选择结果"].map((label) => (
                <th key={label} scope="col">
                  {label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {sample.offers.map(({ shop, price, used, selected }) => (
              <tr
                key={shop === "B" ? sample.hash : shop}
                className={selected ? "selected" : undefined}
              >
                <td>{shop} 家</td>
                <td>¥{price}</td>
                <td>
                  <span className={used ? "used" : "miss"}>
                    {used ? <Check size={18} /> : <Minus size={18} />}
                    {used ? "已引用" : "未引用"}
                  </span>
                </td>
                <td>{selected ? "已选中" : used ? "未选中" : "未参与"}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <div className="sample-result" aria-live="polite" aria-atomic="true">
          <div key={sample.hash}>
            <h3>{sample.title}</h3>
            <p>{sample.reason}</p>
          </div>
          <Link className="intro-link" to={"/app" + sample.hash}>
            体验{sample.label}
            <ArrowRight size={18} />
          </Link>
        </div>
      </div>
      <p className="caption">
        <Info size={16} />
        以上为模拟示例。是否买到最低价由业务端判断，证据平台只核对签名、来源和授权。
      </p>
    </section>
  );
}
