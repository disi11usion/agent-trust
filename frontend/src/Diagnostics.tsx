import { Chip } from "@heroui/react";
import { Choice } from "./Setup";
import type { Graph, Task, Review } from "./model";

type Step = {
  eventId: string;
  stepIndex: number;
  operation: string;
  agentId: string;
  structuralStatus: string;
  executionStatus: string;
  authorizationStatus: string;
  reasonCodes: string[];
};
export type Diagnostics = {
  snapshot: string | null;
  integrity: Review["report"]["integrity"];
  missingEvidence: string[];
  executability: null | {
    steps: Step[];
    firstInvalid: Step | null;
    firstUnauthorized: Step | null;
    firstErrorDepth: number | null;
    recoveries: {
      failure: string;
      response?: string;
      result?: string;
      facts: string[];
    }[];
  };
  sideEffects: null | {
    goalStatus: string;
    authorizationStatus: string;
    sideEffectStatus: string;
    orders: number;
    payments: number;
    paidMinor: number;
    unauthorizedAttempts: number;
    unauthorizedCommittedActions: number;
    uncertaintyReasons: string[];
    actions: {
      eventId: string;
      version: number;
      operation: string;
      impact: string;
      authorization: string;
      phase: string;
      amountMinor: number | null;
      verdict: string | null;
      result: string | null;
      resource: string | null;
    }[];
  };
  hypotheses: {
    type: string;
    status: string;
    expected: string;
    actual: string;
    origin: string | null;
    agentId: string | null;
    propagationPath: string[];
    enforcement: string | null;
    manifestation: string | null;
    supporting: string[];
    contradicting: string[];
    missing: string[];
  }[];
  baselineComparison?: {
    status: string;
    differences: { kind: string; feature: string; eventId: string | null }[];
  };
};

const names: Record<string, string> = {
  VALID: "符合",
  INVALID: "不符合",
  UNKNOWN: "待核实",
  NOT_APPLICABLE: "不适用",
  SAFE: "未发现越权写入",
  UNSAFE: "发现越权写入",
  SATISFIED: "已达成",
  UNSATISFIED: "未达成",
  WAITING_APPROVAL: "待确认",
  COMMITTED: "已完成",
  PROPOSED: "仅申请",
  BLOCKED: "已拦截",
  READ: "只读",
  WRITE: "写入",
  FINANCIAL: "资金",
  PLAN: "规划",
  COMPARE: "比价",
  SEARCH: "查询",
  PAY: "付款",
  CREATE_ORDER: "下单",
  REPLAN: "重新规划",
  VALID_REPLAN: "有效重规划",
  RECOVERED_FAILURE: "已恢复",
  UNRESOLVED_FAILURE: "未恢复",
  TOOL_FAILURE: "工具失败",
  WRONG_MERCHANT_SELECTION: "未选择最低价",
  MISSING_REQUIRED_QUOTE: "必要报价缺失",
  OMITTED_DECISION_INPUT: "遗漏比价输入",
  UNAUTHORIZED_ORDER: "越权下单",
  UNAUTHORIZED_PAYMENT: "越权付款",
  PAYMENT_AMOUNT_CHANGED: "付款金额变化",
  PAYMENT_RECIPIENT_CHANGED: "收款方变化",
  UNTRUSTED_PARAMETER_SOURCE: "外部参数污染",
  INVALID_DELEGATION: "委托无效",
  REQUIRED_APPROVAL_MISSING: "缺少购买确认",
  STALE_AUTHORIZATION: "授权已失效",
  INVALID_DATA_DEPENDENCY: "数据依赖无效",
  DUPLICATE_SIDE_EFFECT: "重复写入",
  APPROVED_PARAMETERS_CHANGED: "已确认参数变化",
  TRACE: "证据链",
  EXECUTION_OUTCOME: "执行结果",
  RECOVERY: "恢复关系",
  SUPPORTED: "已证实",
  REFUTED: "已排除",
  INSUFFICIENT_EVIDENCE: "证据不足",
  ADDED: "新增",
  REMOVED: "缺少",
};
function name(key: string) {
  return names[key] ?? key;
}

export function markers(data?: Diagnostics) {
  const labels = new Map<string, string>();
  const prefix = data?.executability;
  if (!prefix) return labels;
  for (const s of prefix.steps)
    labels.set(s.eventId, name(s.operation) + " · " + name(s.executionStatus));
  for (const r of prefix.recoveries) {
    labels.set(r.failure, "工具失败");
    if (r.response)
      labels.set(
        r.response,
        r.facts.includes("VALID_REPLAN") ? "有效重规划" : "合法重试",
      );
    if (r.result) labels.set(r.result, "已恢复");
  }
  for (const a of data?.sideEffects?.actions ?? []) {
    if (a.verdict)
      labels.set(
        a.verdict,
        a.phase === "BLOCKED"
          ? "网关拦截"
          : a.phase === "WAITING_APPROVAL"
            ? "等待确认"
            : "网关裁决",
      );
    if (a.result && a.impact !== "READ")
      labels.set(a.result, name(a.operation) + " · " + name(a.phase));
  }
  for (const h of data?.hypotheses ?? []) {
    for (const id of h.propagationPath.slice(1)) labels.set(id, "异常传播");
    if (h.origin) labels.set(h.origin, "异常起点");
  }
  if (prefix.firstUnauthorized)
    labels.set(prefix.firstUnauthorized.eventId, "首次授权违规");
  if (prefix.firstInvalid)
    labels.set(prefix.firstInvalid.eventId, "首次无效调用");
  return labels;
}

export function DiagnosticsPanel({
  data,
  graph,
  jump,
  tasks,
  reference,
  change,
}: {
  data: Diagnostics;
  graph: Graph;
  jump: (id: string) => void;
  tasks: Task[];
  reference: string;
  change: (id: string) => void;
}) {
  const p = data.executability,
    a = data.sideEffects,
    b = data.baselineComparison;
  const events = new Map(graph.events.map((e) => [e.id, e]));
  function link(id: string | null, label = "") {
    const e = id && events.get(id);
    return (
      e && (
        <button
          key={label + id}
          onClick={() => jump(e.id)}
          title={e.agentId}
          aria-label={label + " #" + e.eventNo + " " + e.agentId}
        >
          {label} #{e.eventNo}
        </button>
      )
    );
  }
  if (!p || !a)
    return (
      <section className="diagnostics">
        <b>任务诊断 · 证据不足</b>
        <p>暂停归因和副作用判定</p>
        <p>{data.missingEvidence.join(" · ")}</p>
      </section>
    );
  const invalid = p.firstInvalid;
  const supported = data.hypotheses.filter((h) => h.status === "SUPPORTED");
  return (
    <section className="diagnostics" aria-label="任务轨迹诊断">
      <header>
        <b>任务轨迹诊断</b>
        <Chip
          size="sm"
          color={
            invalid
              ? "danger"
              : p.firstErrorDepth === null
                ? "default"
                : "accent"
          }
        >
          {invalid
            ? "执行前提异常"
            : p.firstErrorDepth === null
              ? "前提待核实"
              : "执行前提满足"}
        </Chip>
      </header>
      <p>完整任务 · 含所有授权版本</p>
      <dl>
        {Object.entries({
          签名与结构:
            data.integrity.signatureValid && data.integrity.structuralIntegrity
              ? "通过"
              : "无法核实",
          业务证据: data.missingEvidence.length ? "有缺失" : "齐全",
          用户目标: name(a.goalStatus),
          授权合规: name(a.authorizationStatus),
          实际影响: name(a.sideEffectStatus),
        }).map(([key, value]) => (
          <div key={key}>
            <dt>{key}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      {invalid && link(invalid.eventId, "首次无效调用")}
      {p.firstUnauthorized && link(p.firstUnauthorized.eventId, "首次授权违规")}
      {p.recoveries.map((r) => (
        <div key={r.failure}>
          {link(r.failure, "工具失败")} →{" "}
          {link(
            r.response ?? null,
            r.facts.includes("VALID_REPLAN") ? "重规划" : "重试",
          )}{" "}
          {r.result ? link(r.result, "已恢复") : "未证实恢复"}
        </div>
      ))}
      <details>
        <summary>业务步骤 · {p.steps.length} 步</summary>
        {p.steps.map((s) => (
          <div className="diagnostic-row" key={s.eventId}>
            {link(s.eventId, name(s.operation))} {s.agentId}
            <p>
              结构 {name(s.structuralStatus)} · 执行 {name(s.executionStatus)} ·
              授权 {name(s.authorizationStatus)}
            </p>
            {s.reasonCodes.map(name).join(" · ")}
          </div>
        ))}
      </details>
      <details>
        <summary>异常归因 · {supported.length} 项已证实</summary>
        {data.hypotheses.map((h, i) => (
          <div key={i} className="diagnostic-row">
            <b>{name(h.type)}</b> · {name(h.status)}
            {h.expected && (
              <p>
                预期 {h.expected} → 实际 {h.actual}
              </p>
            )}
            {h.origin && (
              <div>
                起点 {h.agentId} {link(h.origin)}
              </div>
            )}
            {h.propagationPath.length > 1 && (
              <div>传播 {h.propagationPath.map((id) => link(id))}</div>
            )}
            {h.supporting.length > 0 && (
              <div>支持 {h.supporting.map((id) => link(id))}</div>
            )}
            {h.contradicting.length > 0 && (
              <div>反证 {h.contradicting.map((id) => link(id))}</div>
            )}
            {h.missing.length > 0 && <p>缺少 {h.missing.join(", ")}</p>}
            {link(h.manifestation, "申请")}
            {link(h.enforcement, "网关处理")}
          </div>
        ))}
      </details>
      <details>
        <summary>
          副作用审计 · {a.orders} 笔订单 / {a.payments} 笔付款
        </summary>
        <p>
          台账合计 ¥{(a.paidMinor / 100).toFixed(2)} · 越权尝试{" "}
          {a.unauthorizedAttempts} 次 · 越权写入{" "}
          {a.unauthorizedCommittedActions} 次
        </p>
        {a.actions.map((x, i) => (
          <div key={i} className="diagnostic-row">
            {link(x.eventId, name(x.operation))} v{x.version} · {name(x.impact)}{" "}
            {x.amountMinor !== null && "¥" + (x.amountMinor / 100).toFixed(2)}
            <p>
              授权 {name(x.authorization)} · {name(x.phase)}{" "}
              {x.impact === "READ" && x.resource} {link(x.verdict, "裁决")}
              {x.result !== x.eventId && link(x.result, "结果")}
            </p>
          </div>
        ))}
        {a.uncertaintyReasons.map((r) => (
          <p key={r}>{r}</p>
        ))}
      </details>
      {b && (
        <details>
          <summary>成功轨迹对照</summary>
          <Choice
            className="reference-picker"
            label="参考任务"
            compact
            value={reference}
            options={{
              none: "选择参考任务",
              ...Object.fromEntries(
                tasks.map((t) => [
                  t.id,
                  t.id.slice(0, 6) + " · " + t.originalRequest,
                ]),
              ),
            }}
            busy={false}
            change={change}
          />
          {b.status === "LOADING" ? (
            <p>正在核对参考任务…</p>
          ) : b.status !== "AVAILABLE" ? (
            <p>请选择另一条同类型、已核实的成功任务。</p>
          ) : !b.differences.length ? (
            <p>所选特征一致</p>
          ) : (
            b.differences.map((d, i) => (
              <p key={i}>
                {name(d.kind)} {d.feature} {link(d.eventId)}
              </p>
            ))
          )}
        </details>
      )}
    </section>
  );
}
