import type { View } from "../../../shared/src/model";
import { actionName, headline } from "../../../shared/src/words";
import { traceUrl } from "../protocol/ExecutionPoints";
import { api } from "../protocol/api";
import { useQuery } from "@tanstack/react-query";

import { useState } from "react";
import { Link, useNavigate } from "react-router";

/** Tasks created by this browser. Other browsers keep their own list. */
export function History({ id, view }: { id?: string; view?: View }) {
  const navigate = useNavigate();
  const [search, filter] = useState("");
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<{ id: string; originalRequest: string }[]>("tasks"),
  });
  return (
    <aside className="library">
      <label>
        搜索原话或编号
        <input
          aria-label="搜索任务"
          value={search}
          onChange={(e) => filter(e.target.value)}
        />
      </label>
      <form
        className="lookup"
        onSubmit={(e) => {
          e.preventDefault();
          const id = String(new FormData(e.currentTarget).get("event")).trim();
          navigate("/?event=" + encodeURIComponent(id));
        }}
      >
        <input
          name="event"
          aria-label="事件编号"
          placeholder="输入事件 UUID"
          required
        />
        <button className="choice">按事件追溯</button>
      </form>
      {tasks.error && <p>{tasks.error.message}</p>}
      <a href="/trace-api/business">返回业务端</a>
      {!tasks.error &&
        tasks.data
          ?.filter((t) => (t.originalRequest + t.id).includes(search))
          .map((t) => (
            <div key={t.id}>
              <Link
                aria-current={t.id === id ? "page" : undefined}
                key={t.id}
                to={"/" + t.id}
              >
                <small>#{t.id.slice(0, 8)}</small>
                <span>{t.originalRequest}</span>
              </Link>
              {view &&
                view.taskId === t.id &&
                view.events
                  .filter(
                    (e) =>
                      e.eventType === "EXEC_RESULT" ||
                      (e.eventType === "EXEC_REQ" &&
                        !e.application?.receiptEventId),
                  )
                  .map((e) => (
                    <Link
                      className="history-point"
                      key={e.id}
                      to={traceUrl(view, e.id)}
                    >
                      #{e.eventNo} {actionName(e.action)} ·{" "}
                      {headline(e) ?? "申请"}
                    </Link>
                  ))}{" "}
            </div>
          ))}
      {!tasks.error && !tasks.data?.length && <small>当前浏览器暂无任务</small>}
    </aside>
  );
}
