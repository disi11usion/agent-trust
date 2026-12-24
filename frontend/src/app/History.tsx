import { useQuery } from "@tanstack/react-query";
import { FileClock, Plus } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { api } from "../protocol/model";

/** Tasks created by this browser. Other browsers keep their own list. */
export function History({ id }: { id?: string }) {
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
