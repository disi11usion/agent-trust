import { Button, Chip, Drawer, Modal } from "@heroui/react";
import {
  BookOpen,
  Inbox,
  PanelsTopLeft,
  Database,
  Search,
  Moon,
  Sun,
  Monitor,
  History,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  X,
} from "lucide-react";
import { useState, type ReactNode } from "react";
import type { Task } from "../lib/model";

const status: Record<string, string> = {
  COMPLETED: "已比价",
  WAITING_APPROVAL: "待人工确认",
  CANCELLED: "已取消",
  RUNNING: "待执行",
  DENIED: "已拦截",
  FAILED: "调用失败",
  PENDING_CONFIRMATION: "待授权",
};

function ThemeSwitch() {
  const [dark, setDark] = useState(
    () => document.documentElement.dataset.theme === "dark",
  );
  const label = dark ? "切换至浅色主题" : "切换至石墨主题";
  function toggle() {
    const next = dark ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    setDark(!dark);
    try {
      localStorage.setItem("agenttrust.theme", next);
    } catch {
      // Private browsers can disable storage. The current page still switches.
    }
  }
  return (
    <Button
      variant="ghost"
      className="theme-switch"
      aria-label={label}
      onPress={toggle}
    >
      {dark ? <Sun size={17} /> : <Moon size={17} />}
      <span>{dark ? "浅色主题" : "石墨主题"}</span>
    </Button>
  );
}

function Guide() {
  return (
    <Modal>
      <Button variant="ghost" className="guide" aria-label="演示指南">
        <BookOpen size={17} />
        <span>演示指南</span>
      </Button>
      <Modal.Backdrop>
        <Modal.Container>
          <Modal.Dialog className="max-w-md">
            <Modal.CloseTrigger aria-label="关闭" />
            <Modal.Header>
              <Modal.Heading>演示指南</Modal.Heading>
            </Modal.Header>
            <Modal.Body className="guide-body">
              <h3>从一次比价开始</h3>
              <p>
                选择三家商户，预算设为 500
                元。生成授权摘要后，可选择正常比价或异常输入。下单通过后，模拟付款需要手动执行。
              </p>
              <h3>核对授权范围</h3>
              <p>
                「仅查询和比价」可以模拟越权下单。「合理就行」会先展示实际报价，确认购买后重新比价和验证，原授权随即失效。
              </p>
              <h3>对照遗漏报价</h3>
              <p>
                选择「遗漏 B 低价旁支」。在完整执行图中找到
                B，再切到因果子图，检查它有没有进入比价。签名通过也可能缺少必要输入。
              </p>
              <h3>核验会议排期</h3>
              <p>
                选择三人排期，先查看日程如何汇合，再模拟遗漏日程或无共同空闲时段。点击开始时间可追溯每次日历查询。
              </p>
              <h3>回查历史证据</h3>
              <p>
                从任务历史选中一条记录，选择下单或付款申请，再点击「重建调用链」。重建只读取证据，不会再次付款。历史访问依赖本浏览器的
                Cookie。
              </p>
            </Modal.Body>
            <Modal.Footer>
              <Button slot="close">知道了</Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </Modal>
  );
}

export function Shell({
  tasks,
  verifiedAction,
  current,
  busy,
  navigate,
  children,
}: {
  tasks: Task[];
  verifiedAction?: string;
  current?: string;
  busy: boolean;
  navigate: (id?: string) => void;
  children: ReactNode;
}) {
  const [search, setSearch] = useState("");
  const filtered = tasks.filter((t) =>
    (t.originalRequest + t.id)
      .toLowerCase()
      .includes(search.trim().toLowerCase()),
  );
  const [drawer, open] = useState(false);
  const [collapsed, collapse] = useState(false);
  function go(id?: string) {
    setSearch("");
    open(false);
    navigate(id);
  }
  const history = (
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
        {filtered.map((t) => (
          <button
            key={t.id}
            disabled={busy}
            className="task"
            data-state={t.status}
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
                    : (status[t.status] ?? t.status)}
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
  return (
    <div className={collapsed ? "app collapsed" : "app"}>
      <header className="topbar">
        <Drawer>
          <Button
            variant="ghost"
            isIconOnly
            className="menu-toggle"
            aria-label="打开任务历史"
            onPress={() => open(true)}
          >
            <Menu size={21} />
          </Button>
          <Drawer.Backdrop isOpen={drawer} onOpenChange={open}>
            <Drawer.Content placement="left" className="max-w-xs">
              <Drawer.Dialog>
                <Drawer.Header>
                  <Drawer.Heading>任务管理</Drawer.Heading>
                  <Button
                    variant="ghost"
                    slot="close"
                    isIconOnly
                    aria-label="关闭任务历史"
                  >
                    <X size={18} />
                  </Button>
                </Drawer.Header>
                <Drawer.Body className="history">{history}</Drawer.Body>
              </Drawer.Dialog>
            </Drawer.Content>
          </Drawer.Backdrop>
        </Drawer>
        <div className="brand">
          <svg viewBox="0 0 36 36" aria-hidden="true">
            <path
              fill="currentColor"
              d="M18 1 33 8v10c0 8-7 14-15 17C10 32 3 26 3 18V8z"
            />
            <g
              fill="none"
              stroke="var(--mark-ink)"
              strokeWidth="2.4"
              strokeLinecap="round"
            >
              <path d="m11 23 7-12 7 12M12 21h12" />
            </g>
            {[
              [11, 23],
              [18, 11],
              [25, 23],
            ].map(([x, y]) => (
              <circle key={x} cx={x} cy={y} r="3" fill="var(--mark-ink)" />
            ))}
          </svg>
          AgentTrust
        </div>
        <Button
          className="collapse-toggle"
          isIconOnly
          variant="ghost"
          aria-label={collapsed ? "展开任务栏" : "收起任务栏"}
          onPress={() => collapse(!collapsed)}
        >
          {collapsed ? (
            <PanelLeftOpen size={18} />
          ) : (
            <PanelLeftClose size={18} />
          )}
        </Button>
        <h1>
          <PanelsTopLeft size={18} />
          调用链追溯工作台
        </h1>
        <span className="environment">
          <Monitor size={16} />
          本地模拟环境
        </span>
        <ThemeSwitch />
        <Guide />
      </header>
      <main>
        <aside className="history sidebar" aria-label="任务导航">
          {history}
        </aside>
        {children}
      </main>
    </div>
  );
}
