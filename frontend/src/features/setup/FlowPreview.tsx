import { useState } from "react";
import {
  CalendarClock,
  CalendarDays,
  ClipboardList,
  Info,
  Scale,
  ShieldCheck,
  Store,
  UserRound,
  Workflow,
  type LucideIcon,
} from "lucide-react";

type Stage = { label: string; icon: LucideIcon; detail: string; role: string };

// A template illustration, deliberately separate from the persisted evidence graph.
export function FlowPreview({
  external,
  meeting,
  sources,
  intent,
}: {
  external: boolean;
  meeting: boolean;
  sources: string[];
  intent: string;
}) {
  const [active, setActive] = useState("decision");
  const query = intent === "SEARCH_PRODUCT";
  const pending = intent === "UNRESOLVED";
  const start: Stage = {
    label: "用户授权",
    icon: UserRound,
    role: "user",
    detail: "确认请求后，平台将授权范围与版本绑定到后续调用。",
  };
  const plan: Stage = {
    label: "任务规划",
    icon: ClipboardList,
    role: "plan",
    detail: "规划智能体根据用户指定的商户范围，拆分并行询价任务。",
  };
  const branches = sources.map((name): Stage => ({
    label: meeting ? name : "商户 " + name,
    icon: meeting ? CalendarDays : Store,
    role: "source-" + name,
    detail: meeting
      ? "日历智能体查询 " + name + " 的忙碌时段，并记录原始日程。"
      : "搜索智能体查询商户 " + name + " 的原价、运费和优惠，计算到手价。",
  }));
  const decision: Stage = {
    label: meeting ? "排期决策" : "比价决策",
    icon: meeting ? CalendarClock : Scale,
    role: "decision",
    detail: meeting
      ? "调度智能体汇总全部日程，在工作时间内寻找最早的共同空闲时段。"
      : "比价智能体应使用全部 " +
        sources.length +
        " 份报价，按原价加运费减优惠，选出最低到手价。",
  };
  const gateway: Stage = {
    label: external ? "申请评估" : "执行网关",
    icon: ShieldCheck,
    role: "gateway",
    detail: external
      ? "平台从证据图重建下单申请并核对授权和报价。本轮不执行下单或付款。"
      : meeting
        ? "网关核验日程来源、参会人和时长，通过后才能模拟预订。"
        : pending
          ? "下单前需要确认具体报价，补充授权后重新询价和核验。"
          : "下单与付款各自经过网关核验。下单通过后，仍需手动触发模拟付款。",
  };
  const rows = [
    [start],
    ...(meeting ? [] : [[plan]]),
    branches,
    [decision],
    ...(query ? [] : [[gateway]]),
  ];
  const selected = rows.flat().find((node) => node.role === active) ?? decision;
  return (
    <section className="preview-panel" aria-label="调用链预览">
      <h3 className="pane-heading">
        <Workflow size={19} />
        调用链预览<small>流程示意 · 未执行</small>
      </h3>
      <div className="preview-stage">
        <div className="preview-map">
          {rows.map((row, i) => (
            <div className="preview-rank" key={row[0].role}>
              {i > 0 && (
                <Connectors from={rows[i - 1].length} to={row.length} />
              )}
              <div
                className={
                  row.length > 1 ? "preview-nodes parallel" : "preview-nodes"
                }
              >
                {row.map(({ label, icon: Icon, role }) => (
                  <button
                    type="button"
                    key={role}
                    className={"stage-node " + role}
                    aria-pressed={selected.role === role}
                    onClick={() => setActive(role)}
                  >
                    <Icon size={17} />
                    <span>{label}</span>
                  </button>
                ))}
              </div>
            </div>
          ))}
        </div>
      </div>
      <div className="preview-note" aria-live="polite">
        <h4>
          <Info size={15} />
          {selected.label}
          <span>点击节点查看说明</span>
        </h4>
        <p>{selected.detail}</p>
      </div>
    </section>
  );
}

function Connectors({ from, to }: { from: number; to: number }) {
  const n = Math.max(from, to);
  return (
    <svg
      viewBox="0 0 360 44"
      preserveAspectRatio="none"
      className="preview-links"
      aria-hidden="true"
    >
      {Array.from({ length: n }, (_, i) => {
        const column = ((i + 0.5) * 360) / n;
        const port = 180 + (i - (n - 1) / 2) * 32;
        const x = from === 1 ? port : column,
          y = to === 1 ? port : column;
        const delta = Math.sign(y - x) * 8;
        const path =
          x === y
            ? "M" + x + " 0V39"
            : `M${x} 0V14q0 8 ${delta} 8H${y - delta}q${delta} 0 ${delta} 8V39`;
        return (
          <g key={i}>
            <path
              d={path}
              fill="none"
              stroke="currentColor"
              strokeWidth={1.4}
              vectorEffect="non-scaling-stroke"
            />
            <path
              d={`M${y - 3.7} 36H${y + 3.7}L${y} 43Z`}
              fill="currentColor"
            />
          </g>
        );
      })}
    </svg>
  );
}
