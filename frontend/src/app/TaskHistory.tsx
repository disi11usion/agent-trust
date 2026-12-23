import { Button, Chip } from "@heroui/react";
import { Inbox, Database, Search, History, Plus } from "lucide-react";
import type { Task } from "../lib/model";

const status: Record<string, string> = {
  COMPLETED: "已比价",
  WAITING_APPROVAL: "待人工确认",
  CANCELLED: "已取消",
  AUTHORIZED: "执行中",
  RUNNING: "待执行",
  DENIED: "已拦截",
  FAILED: "调用失败",
  PENDING_CONFIRMATION: "待授权",
};

function statusLabel(task: Task) {
  // Only the evidence graph can establish the external run state.
  if (task.external && task.status === "AUTHORIZED") return "查看进度";
  return status[task.status] ?? task.status;
}

export function TaskHistory({
  tasks,
  current,
  verifiedAction,
  busy,
  go,
  search,
  setSearch,
}: {
  tasks: Task[];
  current?: string;
  verifiedAction?: string;
  busy: boolean;
  go: (id?: string) => void;
  search: string;
  setSearch: (text: string) => void;
}) {
  const filtered = tasks.filter((t) =>
    (t.originalRequest + t.id)
      .toLowerCase()
      .includes(search.trim().toLowerCase()),
  );
  return (
    <>
      <Button className="new-task" isDisabled={busy} onPress={() => go()}>
        <Plus size={18} />
        新建任务
      </Button>
      <h2>
        <History size={16} />
        任务历史<output>{tasks.length}</output>
      </h2>
      {tasks.length > 3 && (
        <label className="history-search">
          <Search size={15} />
          <input
            aria-label="搜索任务"
            placeholder="搜索请求或编号"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
      )}
      <div className="task-list">
        {search && !filtered.length && (
          <p className="empty-history">没有匹配的任务</p>
        )}
        {/* Only the current, verified report can confirm the ledger action. */}
        {filtered.map((t) => (
          <button
            key={t.id}
            disabled={busy}
            className="task"
            data-state={t.status}
            data-tone={t.tone}
            data-pending-check={
              (t.status === "COMPLETED" &&
                (t.paid || t.domainId === "scheduling-v1") &&
                !(
                  current === t.id &&
                  verifiedAction === (t.paid ? "PAY" : "BOOK_MEETING")
                )) ||
              undefined
            }
            aria-current={t.id === current ? "page" : undefined}
            onClick={() => go(t.id)}
          >
            <span>
              <code>#{t.id.slice(0, 8)}</code>
              <Chip size="sm" variant="soft">
                {t.paid
                  ? current === t.id && verifiedAction === "PAY"
                    ? "已付款"
                    : "付款待核验"
                  : t.domainId === "scheduling-v1" && t.status === "COMPLETED"
                    ? current === t.id && verifiedAction === "BOOK_MEETING"
                      ? "已预订"
                      : "预订待核验"
                    : statusLabel(t)}
              </Chip>
            </span>
            <span className="task-request">{t.originalRequest}</span>
          </button>
        ))}
        {!tasks.length && (
          <div className="empty-history">
            <Inbox size={28} strokeWidth={1.5} />
            <b>暂无任务记录</b>
            <p>新建的任务会显示在这里</p>
          </div>
        )}
      </div>
      <div className="local-store">
        <Database size={17} />
        <span>
          本地工作区<small>历史记录仅当前浏览器可见</small>
        </span>
      </div>
    </>
  );
}
