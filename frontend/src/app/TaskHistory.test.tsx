import { renderToStaticMarkup } from "react-dom/server";
import { expect, test, vi } from "vitest";
import { TaskHistory } from "./TaskHistory";

test.each([
  [true, "AUTHORIZED", "查看进度"],
  [undefined, "AUTHORIZED", "执行中"],
  [true, "PENDING_CONFIRMATION", "待授权"],
  [true, "已中断", "已中断"],
] as const)(
  "history respects external=%s and status=%s",
  (external, status, label) => {
    const task = { id: "task", originalRequest: "example", status, external };
    const html = renderToStaticMarkup(
      <TaskHistory
        tasks={[task]}
        busy={false}
        go={vi.fn()}
        search=""
        setSearch={vi.fn()}
      />,
    );
    expect(html).toContain(label);
  },
);
