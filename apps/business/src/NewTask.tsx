import { Button } from "@heroui/react";
import { useLayoutEffect, useRef, useState } from "react";
import {
  budgets,
  goals,
  options,
  people,
  requests,
  sentence,
  type Choice,
} from "./options";
import { Orders } from "./Orders";

type Draft = { q: Choice; fixture: string };
const empty: Draft = { q: {}, fixture: "STANDARD" };
function initial(): Draft {
  const linked: Record<string, string> = {
    "#standard": "STANDARD",
    "#wrong": "WRONG_CHOICE",
    "#omission": "OMIT_B",
  };
  const fixture = linked[location.hash];
  if (fixture)
    return { q: { kind: "buy", shops: "3", goal: "low", cap: "500" }, fixture };
  try {
    const saved = JSON.parse(sessionStorage.getItem("request") || "{}");
    const q = requests.find((r) => sentence(r) === saved.text);
    if (q && options(q).some((x) => x.fixture === saved.fixture))
      return { q, fixture: saved.fixture };
  } catch {
    /* Storage is optional. */
  }
  return empty;
}

export function NewTask({
  busy,
  submit,
}: {
  busy: boolean;
  submit: (text: string, fixture: string) => void;
}) {
  const [{ q, fixture }, set] = useState(initial);
  const [notice, say] = useState("");
  const recent = useRef<HTMLElement>(null);
  const top = useRef<number | null>(null);
  const text = sentence(q);
  const choices = options(q);
  const selected = choices.find((o) => o.fixture === fixture) ?? choices[0];
  function change(next: Choice, mode = fixture) {
    top.current = recent.current?.getBoundingClientRect().top ?? null;
    const allowed = options(next).some((x) => x.fixture === mode);
    const reset = !allowed || next.kind !== q.kind || !sentence(next);
    say(
      reset && mode !== "STANDARD"
        ? "之前的表现不适用于当前选择，已恢复正常。"
        : "",
    );
    set({ q: next, fixture: reset ? "STANDARD" : mode });
  }
  useLayoutEffect(() => {
    const el = recent.current;
    if (!el || top.current === null) return;
    const delta = top.current - el.getBoundingClientRect().top;
    top.current = null;
    if (!delta) return;
    if (matchMedia("(prefers-reduced-motion: reduce)").matches) {
      el.previousElementSibling?.lastElementChild?.scrollIntoView({
        block: "nearest",
      });
      return;
    }
    el.animate(
      [{ transform: `translateY(${delta}px)` }, { transform: "translateY(0)" }],
      { duration: 260, easing: "ease-out" },
    );
    el.previousElementSibling?.lastElementChild?.scrollIntoView({
      block: "nearest",
      behavior: "smooth",
    });
  }, [q]);
  function group(
    key: keyof Choice,
    title: string,
    values: Record<string, string>,
  ) {
    const active = q[key]?.split(",") ?? [];
    return (
      <fieldset key={key}>
        <legend>{title}</legend>
        <div className="button-row">
          {Object.entries(values)
            .sort(([a], [b]) => (key === "shops" ? Number(b) - Number(a) : 0))
            .map(([value, label]) => (
              <button
                key={value}
                type="button"
                disabled={busy}
                aria-pressed={active.includes(value)}
                className="choice"
                onClick={() => {
                  if (key === "kind") {
                    if (value !== q.kind)
                      change({ kind: value as Choice["kind"] });
                    return;
                  }
                  if (key === "who")
                    return change({
                      ...q,
                      who: people
                        .filter((p) =>
                          p === value
                            ? !active.includes(p)
                            : active.includes(p),
                        )
                        .join(","),
                    });
                  change({ ...q, [key]: value });
                }}
              >
                {label}
              </button>
            ))}
        </div>
      </fieldset>
    );
  }
  return (
    <>
      <section className="ask">
        <h1>想让助手帮你做什么？</h1>
        <p className="muted">还没有接入真实模型，所以这里用选择代替打字。</p>
        {group("kind", "要办的事", { buy: "采购机械键盘", meet: "预约会议" })}
        {q.kind === "buy" &&
          group("shops", "比较几家", { 3: "三家", 2: "两家" })}
        {q.shops && group("goal", "想怎么买", goals)}
        {q.goal === "low" &&
          group(
            "cap",
            "预算",
            Object.fromEntries(budgets.map((x) => [x, x + " 元"])),
          )}
        {q.kind === "meet" &&
          group(
            "who",
            "谁参加，至少两个人",
            Object.fromEntries(people.map((p) => [p, p])),
          )}
        {q.who?.includes(",") &&
          group("minutes", "开多久", { 30: "30 分钟", 60: "60 分钟" })}
        {notice && <p role="status">{notice}</p>}
        {text && (
          <div className="finish">
            <label>
              模拟智能体的表现
              <select
                aria-describedby="hint"
                value={fixture}
                disabled={busy}
                onChange={(e) => change(q, e.target.value)}
              >
                {choices.map((o) => (
                  <option key={o.fixture} value={o.fixture}>
                    {o.label}
                  </option>
                ))}
              </select>
            </label>
            <p id="hint" className="muted">
              {selected.hint}
            </p>
            <p className="said">
              <small>会作为用户原话保存</small>
              <b>{text}</b>
            </p>
            <div className="spread">
              <button
                disabled={busy}
                onClick={() => {
                  change({}, "STANDARD");
                  try {
                    sessionStorage.removeItem("request");
                  } catch {}
                  document
                    .querySelector<HTMLButtonElement>(".ask button")
                    ?.focus();
                }}
              >
                重新选择
              </button>
              <Button
                isDisabled={busy}
                onPress={() => {
                  try {
                    sessionStorage.setItem(
                      "request",
                      JSON.stringify({ text, fixture }),
                    );
                  } catch {}
                  submit(text, fixture);
                }}
              >
                核对需求
              </Button>
            </div>
            <small>
              下一步先核对，不会直接{q.kind === "meet" ? "预约" : "下单"}。
            </small>
          </div>
        )}
      </section>
      <section ref={recent} className="recent">
        <h2>最近的订单</h2>
        <Orders recent />
      </section>
    </>
  );
}
