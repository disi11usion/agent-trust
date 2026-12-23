import { Button, Drawer } from "@heroui/react";
import {
  PanelsTopLeft,
  Monitor,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  X,
} from "lucide-react";
import { SiteNav } from "./SiteNav";
import { TaskHistory } from "./TaskHistory";
import { ThemeSwitch, Guide } from "./HeaderActions";
import { useState, type ReactNode } from "react";
import type { Task } from "../lib/model";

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
  const [drawer, open] = useState(false);
  const [collapsed, collapse] = useState(false);
  function go(id?: string) {
    setSearch("");
    open(false);
    navigate(id);
  }

  // Share the filter between the desktop sidebar and mobile drawer.
  const history = (
    <TaskHistory
      tasks={tasks}
      current={current}
      verifiedAction={verifiedAction}
      busy={busy}
      go={go}
      search={search}
      setSearch={setSearch}
    />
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
                <Drawer.Body className="history">
                  <SiteNav />
                  {history}
                </Drawer.Body>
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
        <SiteNav />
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
