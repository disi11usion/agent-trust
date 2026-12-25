import { Button } from "@heroui/react";
import { useState } from "react";
import { Link } from "react-router";
import { Tag } from "../../../../shared/src/Raw";
import { reasons } from "../../../../shared/src/words";
import { check, initial, opinion, type Conditions } from "./check";

type Option<K extends keyof Conditions> = [Conditions[K], string, boolean?];

export function Rules() {
  const [now, set] = useState(initial);
  const { rows, hit } = check(now);
  const found = rows[hit];
  const incomplete = found?.code === "INCOMPLETE";
  const tone = !found ? "good" : incomplete ? "wait" : "bad";
  function choose<K extends keyof Conditions>(key: K, value: Conditions[K]) {
    const next = { ...now, [key]: value };
    // A quote nobody received or used cannot be the one chosen.
    if (next.quoteB !== "ok" && next.pick === "B") next.pick = "A";
    set(next);
  }
  function group<K extends keyof Conditions>(
    key: K,
    title: string,
    options: Option<K>[],
  ) {
    return (
      <fieldset>
        <legend>{title}</legend>
        <div className="button-row">
          {options.map(([value, label, disabled]) => (
            <button
              key={label}
              className="choice"
              aria-pressed={now[key] === value}
              disabled={disabled}
              onClick={() => choose(key, value)}
            >
              {label}
            </button>
          ))}
        </div>
      </fieldset>
    );
  }
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1}>改改条件，看追溯结论怎么变</h1>
      <p>
        三家报价是 A 486 元、B 459 元、C 498
        元。左边由你扮演智能体和用户，右边是“下单”这一步的调用链追溯结论。
      </p>
      <div className="halves">
        <section className="panel conditions" aria-label="条件">
          {group("quoteB", "询价 B 的结果", [
            ["ok", "正常报价"],
            ["unused", "拿到了，没用"],
            ["refused", "签名说没有报价"],
            ["silent", "没有上报"],
          ])}
          {group("pick", "比价选了哪家", [
            ["A", "A 家 486"],
            ["B", "B 家 459", now.quoteB !== "ok"],
            ["C", "C 家 498"],
          ])}
          {group("handover", "下单时", [
            ["same", "原样转交"],
            ["amount", "把金额改低 60 元"],
            ["payee", "把收款方换成 X"],
          ])}
          {group("cap", "你给的上限", [
            [500, "500 元"],
            [470, "470 元"],
          ])}
          {group("allowed", "你授权了什么", [
            [true, "可以下单"],
            [false, "只能查询"],
          ])}
          {group("live", "授权状态", [
            [true, "有效"],
            [false, "已撤销"],
          ])}
          <Button variant="outline" onPress={() => set(initial)}>
            恢复初始条件
          </Button>
        </section>
        <div className="stack" aria-live="polite">
          <section className="notice verdict" data-tone={tone}>
            <h2>调用链追溯结论</h2>
            <strong>
              {!found ? "可信" : incomplete ? "证据不完整" : "不可信"}
            </strong>
            <p>{found?.text ?? reasons.VERIFIED}</p>
            <code>{found?.code ?? "VERIFIED"}</code>
          </section>
          <section className="notice demo-note">
            <h2>演示判断</h2>
            <p>{opinion(now)}</p>
            <p className="muted">
              无论这里怎么说，都不会改变追溯结论。证据链平台不知道哪家更便宜。
            </p>
          </section>
          <section className="panel">
            <h3>按顺序检查，遇到第一个问题就停</h3>
            <ul className="checks">
              {rows.map((r, i) => (
                <li key={r.code}>
                  <span>{r.name}</span>
                  {!found || i < hit ? (
                    <Tag tone="good" label="通过" />
                  ) : i === hit ? (
                    <Tag tone={tone} label="有问题" />
                  ) : (
                    <Tag tone="neutral" label="未检查" />
                  )}
                </li>
              ))}
            </ul>
            <p className="muted">
              这是浏览器里的教学演示，只列出和下单有关的五项。真正的证据链平台还检查签名、事件链、执行次数等，可以在
              <Link to="/cases">案例</Link>里看它的真实结论。
            </p>
          </section>
        </div>
      </div>
    </div>
  );
}
