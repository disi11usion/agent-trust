import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { api } from "../../lib/api";
import { matchesReview, type Graph, type Review } from "../../lib/model";
import { CaseCards } from "./CaseList";
import type { CaseKey } from "./cases";
import { Lineage } from "./Lineage";
import { verdict } from "./verdict";

export function Trust({
  name,
  id,
  graph,
}: {
  name: CaseKey;
  id: string;
  graph: Graph;
}) {
  const result = verdict(name, graph);
  const request = graph.run?.paymentRequestId ?? graph.run?.requestId;
  const review = useQuery({
    queryKey: ["trace-report", request, graph.events.length],
    enabled: !!request,
    queryFn: async () => {
      const report = await api<Review>(`/events/${request}/trace-report`);
      if (!matchesReview(report, id, request!))
        throw Error("重建报告与当前任务不匹配。");
      return report;
    },
  });
  const deviation = graph.events.find((e) => e.id === result.deviation);
  return (
    <>
      <section
        className="notice verdict"
        data-tone={result.tone}
        aria-label="结论"
      >
        <h2>{result.title}</h2>
        <p>{result.detail}</p>
        {!result.expected && (
          <p>这次运行没有得到案例预期的结果，以上按实际证据说明。</p>
        )}
        <p>
          <code>
            {[
              ...result.codes,
              ...(deviation ? [`首次偏移 #${deviation.eventNo}`] : []),
            ].join(" · ")}
          </code>
        </p>
      </section>
      <div className="halves">
        {review.data ? (
          <Lineage key={request} graph={graph} review={review.data} />
        ) : (
          <section className="panel">
            <h2>这个字段从哪里来</h2>
            {review.isError ? (
              <p role="alert">{review.error.message}</p>
            ) : (
              <p role="status">
                {request ? "正在从数据库重建证据…" : "这次运行没有提出申请。"}
              </p>
            )}
          </section>
        )}
        <Decisions id={id} graph={graph} />
      </div>
      <h2>再看一个案例</h2>
      <CaseCards except={name} />
    </>
  );
}

const orders: Record<string, [string, string]> = {
  EXECUTED: ["查到可信结论后接单，已交回执", "已接单"],
  DENIED: ["查到不可信的结论，没有接单", "没有接单"],
};
const payments: Record<string, [string, string]> = {
  EXECUTED: ["你确认后，商户再次查询并收款，已交回执", "已收款"],
  // A refused payment request never leaves the platform, so it stays PROPOSED.
  DENIED: ["平台没有签发付款凭证，商户没有收到这次请求", "没有发生"],
  PROPOSED: ["申请通过了核验，等你确认", "等你确认"],
};

function Decisions({ id, graph }: { id: string; graph: Graph }) {
  const run = graph.run;
  const trusted = ![run?.assessment, run?.paymentAssessment].some(
    (a) => a?.decision === "DENY",
  );
  const known = graph.integrity?.trusted !== false && run?.assessment;
  return (
    <section className="panel" aria-label="谁做了决定">
      <h2>结论之后，谁做了决定</h2>
      <ul className="facts">
        <li>
          <span>
            平台<small>只回答证据可不可信，不决定买不买</small>
          </span>
          <span className={`tag ${known && trusted ? "good" : "bad"}`}>
            {!known ? "没有结论" : trusted ? "可信" : "不可信"}
          </span>
        </li>
        {run?.executions?.map((e) => {
          const pay = e.action === "PAY";
          const [text, label] = (pay ? payments : orders)[
            pay &&
            e.state === "PROPOSED" &&
            run.paymentAssessment?.decision === "DENY"
              ? "DENIED"
              : e.state
          ] ?? [
            e.state === "MISMATCH"
              ? "回执与申请不符，需要人工核对"
              : "还没有收到回执，不能认为没有执行",
            e.state === "MISMATCH" ? "回执不符" : "等待回执",
          ];
          return (
            <li key={e.requestId}>
              <span>
                商户 · {pay ? "付款" : "下单"}
                <small>{text}</small>
              </span>
              <span
                className={`tag ${e.state === "EXECUTED" ? "good" : e.state === "MISMATCH" ? "bad" : "neutral"}`}
              >
                {label}
              </span>
            </li>
          );
        })}
      </ul>
      <p className="callout">
        签名有效只说明“这话是谁说的”，不说明“这话是对的”。所以结论还要看依据和来源。
      </p>
      <Link to={"/workbench/" + id}>在工作台看完整证据图</Link>
    </section>
  );
}
