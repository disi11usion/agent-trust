import { Button } from "@heroui/react";
import { ArrowRight } from "lucide-react";
import { useState } from "react";
import { useLocation } from "react-router";
import { demo } from "../protocol/plugin";

const examples = demo?.examples ?? [];
// Published example links name their scenario in the hash.
const linked: Record<string, string> = {
  "#wrong": "WRONG_CHOICE",
  "#omission": "OMIT_B",
};

export function NewTask({
  busy,
  submit,
}: {
  busy: boolean;
  submit: (text: string, fixture?: string) => void;
}) {
  const { hash } = useLocation();
  const [choice, choose] = useState(() =>
    Math.max(
      0,
      examples.findIndex((e) => e.fixture === linked[hash]),
    ),
  );
  const [text, edit] = useState(examples[choice]?.text ?? "");
  const selected = examples[choice];
  function use(index: number) {
    choose(index);
    edit(examples[index].text);
  }
  return (
    <>
      <h1 tabIndex={-1}>新建任务</h1>
      <p>证据链平台先保存原文。入口智能体给出理解和建议授权，由你确认。</p>
      <section className="panel">
        {selected && (
          <div className="halves">
            <label>
              演示场景
              <select
                value={selected.group}
                onChange={(e) =>
                  use(examples.findIndex((x) => x.group === e.target.value))
                }
              >
                {[...new Set(examples.map((x) => x.group))].map((group) => (
                  <option key={group}>{group}</option>
                ))}
              </select>
            </label>
            <label>
              演示条件
              <select
                value={choice}
                onChange={(e) => use(Number(e.target.value))}
              >
                {examples.map(
                  (x, i) =>
                    x.group === selected.group && (
                      <option key={i} value={i}>
                        {x.label}
                      </option>
                    ),
                )}
              </select>
            </label>
          </div>
        )}
        <label>
          用户原文
          <textarea
            rows={4}
            maxLength={2000}
            value={text}
            onChange={(e) => edit(e.target.value)}
          />
        </label>
        <div className="head60">
          <small>仅使用模拟资料，{text.length} / 2000</small>
          <Button
            isDisabled={busy || !text.trim()}
            onPress={() => submit(text, selected?.fixture)}
          >
            查看入口声明
            <ArrowRight size={16} />
          </Button>
        </div>
      </section>
    </>
  );
}
