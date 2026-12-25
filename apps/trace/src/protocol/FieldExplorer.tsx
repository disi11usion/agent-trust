import { Button } from "@heroui/react";
import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { caption, CopyTraceLink, traceUrl } from "./ExecutionPoints";
import { DriftPanel } from "./DriftPanel";
import { FieldCanvas } from "./FieldCanvas";
import { FieldInfo } from "./FieldInfo";
import {
  fieldUrl,
  indexFields,
  issueText,
} from "../../../shared/src/fieldGraph";

import type { EventReport } from "../../../shared/src/model";
import { Raw } from "../../../shared/src/Raw";
import { fieldName } from "../../../shared/src/words";
type Pick = (id: string) => void;

export function FieldExplorer({
  view: v,
  reload,
}: {
  view: EventReport;
  reload: () => void;
}) {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [raw, setRaw] = useState(false);
  const index = useMemo(() => indexFields(v), [v]);
  const owner = params.get("fieldEvent") ?? v.currentEventId;
  const field = params.get("field") ?? "";
  const graph = useMemo(() => index?.(owner, field), [index, owner, field]);
  const focus = v.events.find((e) => e.id === v.currentEventId)!;
  const back = traceUrl(v, focus.id);
  const inspect = (id: string) => navigate(back + "&inspect=" + id);
  const item = graph?.items.get(params.get("node") ?? graph.root.id);
  const choose: Pick = (id) => {
    const next = new URLSearchParams(params);
    next.set("node", id);
    navigate("?" + next, { replace: true });
    if (matchMedia("(max-width:1100px)").matches || graph?.wide)
      document.getElementById("field-info")?.scrollIntoView({ block: "start" });
  };
  useEffect(() => {
    window.scrollTo(0, 0);
    document
      .querySelector<HTMLElement>(".reading h1")
      ?.focus({ preventScroll: true });
  }, [owner, graph?.root.id]);
  if (!graph || !item)
    return (
      <>
        <p role="alert" className="notice" data-tone="bad">
          找不到该字段或依赖关系无效，请核对事件与字段名。
        </p>
        <Link to={back}>返回事件追溯</Link>
      </>
    );
  const { root, issues } = graph;
  return (
    <Raw value={raw}>
      <div className="head60">
        <h1 tabIndex={-1}>字段追溯</h1>
        <div className="button-row">
          <Link to={back}>返回事件追溯</Link>
          <Button variant="outline" onPress={() => setRaw(!raw)}>
            {raw ? "只看中文" : "显示原始字段"}
          </Button>
          <CopyTraceLink key={item.id} />
          <Button variant="outline" onPress={reload}>
            重新核验
          </Button>
        </div>
      </div>
      <div className="trace-header">
        <label>
          追溯字段 · {caption(root.event)}
          <select
            aria-label="追溯字段"
            value={root.field}
            onChange={(e) =>
              navigate(fieldUrl(v, focus.id, owner, e.target.value))
            }
          >
            {root.event.lineage!.map((l) => (
              <option key={l.field} value={l.field}>
                {fieldName(l.field)} · {l.field}
              </option>
            ))}
          </select>
        </label>
        <div>
          <b>原追溯起点 · {caption(focus)}</b>
          <br />
          <small>
            任务 #{v.taskId.slice(0, 8)} · {graph.items.size} 个字段节点 ·{" "}
            {issues.length ? issues.length + " 项待核对" : "声明依赖已展开"}
          </small>
          {focus.executionBinding && (
            <div>
              <button
                className="jump"
                onClick={() => inspect(focus.executionBinding!.verdictEventId)}
              >
                查看起点执行依据
              </button>
            </div>
          )}
        </div>
      </div>
      <DriftPanel view={v} inspect={inspect} choose={choose} />
      {!!issues.length && (
        <div className="notice" data-tone="bad">
          {issues.map((i, k) => (
            <div key={k}>
              <button className="jump" onClick={() => choose(i.target)}>
                #{graph.items.get(i.target)!.event.eventNo} {i.reference} ·{" "}
                {issueText[i.reason]}
              </button>
            </div>
          ))}
        </div>
      )}
      <div className={graph.wide ? "trace-pair field-wide" : "trace-pair"}>
        <section className="panel">
          <div className="head60">
            <h2>字段依赖图</h2>
            <button className="jump" onClick={() => choose(root.id)}>
              定位根字段
            </button>
          </div>
          <p className="muted">
            箭头从依据指向结果。粗线标记选中，点线表示计算声明，虚线表示候选或中断。
          </p>
          <FieldCanvas
            graph={graph}
            picked={item.id}
            select={choose}
            analysis={v.driftAnalysis}
          />
        </section>
        <FieldInfo
          view={v}
          graph={graph}
          item={item}
          choose={choose}
          inspect={inspect}
          raw={raw}
        />
      </div>
    </Raw>
  );
}
