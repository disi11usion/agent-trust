import { useLocation, useParams } from "react-router";
import { TracePage } from "../protocol/TracePage";
import { Report } from "../protocol/Report";
import { useAgents, useTask } from "../protocol/useTask";
import { History } from "./History";

export function Workbench() {
  const { id } = useParams();
  const event = new URLSearchParams(useLocation().search).get("event");
  return event === null ? (
    <TaskPage id={id} />
  ) : (
    <TracePage key={JSON.stringify([id, event])} taskId={id} eventId={event} />
  );
}
function TaskPage({ id }: { id?: string }) {
  const agents = useAgents(),
    task = useTask(id);
  const { view, error } = task;
  return (
    <div className="desk60">
      <History id={id} view={view} />
      <div className="reading">
        {error && (
          <p role="alert" className="notice" data-tone="bad">
            {error}
          </p>
        )}
        {!id ? (
          <>
            <h1>选择一次执行</h1>
            <p>
              从任务历史打开一条记录，选择申请、签名结论或回执，也可以直接输入事件编号。
            </p>
            <p>
              <a href="/trace-api/business">去业务端提交需求</a>
            </p>
          </>
        ) : view?.version ? (
          <Report key={id} v={view} agents={agents.data ?? []} task={task} />
        ) : view ? (
          <>
            <h1>等待授权</h1>
            <p>{view.originalRequest}</p>
            <a href={"/trace-api/business?task=" + id}>去业务端核对声明</a>
          </>
        ) : null}
      </div>
    </div>
  );
}
