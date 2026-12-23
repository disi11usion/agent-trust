import { lazy, Suspense } from "react";
import { views } from "../lib/graph";
import { useWorkbench } from "./useWorkbench";
import { Button, Spinner } from "@heroui/react";
import { Maximize2, Minimize2 } from "lucide-react";
import { Shell } from "./Shell";
import { Setup } from "../features/setup/Setup";
import { TraceToolbar } from "../features/trace/TraceToolbar";
import { Inspector } from "../features/trace/Inspector";
import { Timeline } from "../features/trace/Timeline";

const Canvas = lazy(() => import("../features/trace/Canvas"));

export function Workbench() {
  const { shell, toolbar, setup, loading, error, refresh, selection } =
    useWorkbench();
  const {
    review,
    view,
    expanded,
    expand,
    focus,
    visible,
    field,
    path,
    inspect,
    showView,
    traceField,
    selectEvidence,
  } = selection;
  return (
    <Shell {...shell}>
      {error && (
        <div className="error" role="alert">
          {error.message}
          <Button size="sm" variant="ghost" onPress={refresh}>
            刷新数据
          </Button>
        </div>
      )}
      {loading ? (
        <div className="loading">
          <Spinner aria-label="加载任务" />
        </div>
      ) : !toolbar ? (
        <Setup {...setup} />
      ) : (
        <>
          <article className="workspace">
            <TraceToolbar {...toolbar} inspect={inspect} />
            <nav className="views" aria-label="图形视图">
              {views.map((v) => (
                <button
                  key={v}
                  aria-pressed={view === v}
                  disabled={
                    (!review ||
                      review.report.reconstructionStatus === "INVALID") &&
                    v !== views[0]
                  }
                  onClick={() => showView(v)}
                >
                  {v}
                </button>
              ))}
            </nav>
            <div className="plot">
              {toolbar.graph && (
                <Suspense fallback={<Spinner aria-label="加载画布" />}>
                  <Canvas
                    key={toolbar.task.id}
                    graph={toolbar.graph}
                    path={path}
                    review={review}
                    view={view}
                    select={inspect}
                    selected={focus?.id}
                    expanded={expanded}
                  />
                </Suspense>
              )}
              <Button
                size="sm"
                className="expand"
                variant="outline"
                onPress={() => expand(!expanded)}
              >
                {expanded ? <Minimize2 size={15} /> : <Maximize2 size={15} />}
                {expanded ? "按委托折叠" : "展开全部事件"}
              </Button>
              <a className="jump" href="#evidence">
                查看证据 ↓
              </a>
            </div>
            <Timeline
              events={visible?.events ?? []}
              selected={focus?.id}
              select={inspect}
            />
          </article>
          {visible && (
            <Inspector
              key={review?.report.currentEventId ?? toolbar.task.id}
              taskId={toolbar.task.id}
              run={toolbar.graph?.run}
              allEvents={toolbar.graph?.events ?? []}
              busy={toolbar.busy}
              jump={toolbar.send}
              traceRisk={selection.traceRisk}
              graph={visible}
              review={review}
              event={focus}
              field={field}
              trace={traceField}
              select={selectEvidence}
            />
          )}
        </>
      )}
    </Shell>
  );
}
