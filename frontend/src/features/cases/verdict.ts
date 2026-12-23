import type { Graph } from "../../lib/model";
import { outcome } from "../../lib/outcome";
import { cases, type CaseKey } from "./cases";

/**
 * Case wording applies only when the platform reached the reason this case is about.
 * Anything else, such as a revoked grant or an untrusted chain, keeps the general wording.
 */
export function verdict(key: CaseKey, graph: Graph) {
  const run = graph.run;
  const general = outcome(graph);
  const assessment = [run?.paymentAssessment, run?.assessment].find(
    (a) => a?.decision === "DENY",
  );
  const settled =
    graph.integrity?.trusted !== false &&
    run?.state === "ENDED" &&
    !run.possiblyExecuted &&
    !run.executions?.some((e) => e.state === "MISMATCH");
  const reason = assessment?.reasonCode ?? run?.assessment?.reasonCode;
  const { title, why, reason: expected } = cases[key];
  if (settled && reason === expected)
    return {
      expected: true,
      tone: assessment ? "bad" : "good",
      title,
      detail: why,
      codes: [reason],
      deviation: assessment?.firstDeviation ?? undefined,
    };
  return {
    expected: false,
    tone: general?.tone ?? "wait",
    title: general?.title ?? "还没有结论",
    detail: general?.detail ?? "平台还没有取得可以核验的申请。",
    codes: general?.codes ?? [],
    deviation: general?.deviation,
  };
}
