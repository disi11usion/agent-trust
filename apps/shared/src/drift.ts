import type { FieldIssue } from "./fieldGraph";

export const explanations = {
  CHANGED: "结果与已核对的直接依据不同。",
  REPEATED: "结果沿用了不同的转交值。与原值的差异只计一次。",
  RESTORED: "结果恢复为原值，转交偏移仍存在，来源连续性未得到证明。",
  CHANGED_AGAIN: "转交值和原值不同，结果又与两者不同。",
  COMPUTED: "计算声明引用了偏移输入，无法据此判断计算结果是否变化。",
  REGISTRATION_ONLY: "执行登记转交的参数有差异，未据此推断已执行。",
};
export const modes = {
  CHANGED: "结果值发生偏移",
  VALUE: "明确值传递",
  DECLARED: "声明依赖",
  INTERRUPTED: "证据中断",
};
export type Observation = {
  id: string;
  stage: "TRANSFER" | "RESULT";
  eventId: string;
  signer: string;
  callEventId: string;
  attemptId: string;
  caller: string;
  callee: string;
  sourceNodeId: string;
  sourceEventId: string;
  sourceField: string;
  targetNodeId: string | null;
  resultEventId: string | null;
  resultField: string | null;
  reporter: string | null;
  original: string | null;
  forwarded: string | null;
  actual: string | null;
  sensitive: boolean;
  outcome: keyof typeof explanations;
};
export type DriftAnalysis = {
  focusEventId: string;
  executionRequestEventId: string | null;
  authorizationVersion: number | null;
  roots: string[];
  firstDrifts: string[];
  observations: Observation[];
  pathNodeIds: string[];
  affectedFields: { nodeId: string; mode: keyof typeof modes }[];
  affectedCalls: string[];
  affectedExecutions: string[];
  callDifferences: {
    callEventId: string;
    sourceEventId: string;
    field: string;
  }[];
  boundaries: FieldIssue[];
  unlocalizedVerdict: boolean;
};
export const firstChanges = (analysis: DriftAnalysis) => {
  const ids = new Set(analysis.firstDrifts);
  return analysis.observations.filter((o) => ids.has(o.id));
};
