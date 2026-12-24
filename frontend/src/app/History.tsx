import { useQuery } from "@tanstack/react-query";
import { FileClock, Plus } from "lucide-react";
import { useState } from "react";
import { Link, useNavigate } from "react-router";
import { api } from "../protocol/model";

/** Tasks created by this browser. Other browsers keep their own list. */
export function History({ id }: { id?: string }) {
  const navigate = useNavigate();
  const [search, filter] = useState("");
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<{ id: string; originalRequest: string }[]>("tasks"),
  });
  return (
    <aside className="library">
      <Link className="new60" to="/workbench">
        <Plus size={17} />
        新建任务
      </Link>
      <form
        className="lookup"
        onSubmit={(e) => {
          e.preventDefault();
          const id = String(new FormData(e.currentTarget).get("event")).trim();
          navigate("/workbench?event=" + encodeURIComponent(id));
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
      <h2>
        <FileClock size={17} />
        任务历史
      </h2>
      <input
        aria-label="搜索任务"
        placeholder="搜索原文或编号"
        value={search}
        onChange={(e) => filter(e.target.value)}
      />
      {tasks.data
        ?.filter((t) => (t.originalRequest + t.id).includes(search))
        .map((t) => (
          <Link
            aria-current={t.id === id ? "page" : undefined}
            key={t.id}
            to={"/workbench/" + t.id}
          >
            <small>#{t.id.slice(0, 8)}</small>
            <span>{t.originalRequest}</span>
          </Link>
        ))}
      {!tasks.data?.length && <small>当前浏览器暂无任务</small>}
    </aside>
  );
}
