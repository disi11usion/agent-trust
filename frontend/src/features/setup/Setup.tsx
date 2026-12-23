import { Button } from "@heroui/react";
import {
  ArrowRight,
  Check,
  FileText,
  LockKeyhole,
  SlidersHorizontal,
} from "lucide-react";
import { DraftFields } from "./DraftFields";
import { FlowPreview } from "./FlowPreview";
import type { Task, Proposal } from "../../lib/model";

import { TaskAudit } from "../trace/TaskAudit";
import { Authorization } from "./Authorization";
import { SCHEDULING, requestText, type Draft } from "./draft";

export function Setup({
  task,
  proposal,
  external,
  draft,
  setDraft,
  busy,
  send,
  scenario,
  setScenario,
}: {
  draft: Draft;
  setDraft: (draft: Draft) => void;
  task?: Task;
  proposal?: Proposal | null;
  external: boolean;
  busy: boolean;
  send: (action: "confirm" | "new") => void;
  scenario: string;
  setScenario: (s: string) => void;
}) {
  const { domain, attendees, count, mode, budget } = draft;
  const kind = task?.domainId ?? domain;
  const meeting = kind === SCHEDULING;
  const valid =
    meeting || mode !== "PURCHASE_PRODUCT" || /^[1-9][0-9]{0,6}$/.test(budget);
  const intent = proposal?.intent.type ?? (meeting ? "BOOK_MEETING" : mode);
  const sources = meeting
    ? (proposal?.intent.limits?.attendees ?? attendees).split(",")
    : (task ? task.originalRequest.startsWith("比较两家") : count === "两")
      ? ["A", "B"]
      : ["A", "B", "C"];
  return (
    <article className="setup">
      <div className="setup-inner">
        <div className="setup-heading">
          <div>
            <h2>{task ? "确认授权" : "新建任务"}</h2>
            <p>
              {task
                ? "核对用户请求与授权范围，选择本次模拟输入。"
                : "配置多智能体任务，追溯从用户授权到关键执行的完整过程。"}
            </p>
          </div>
          <ol className="steps" aria-label="任务进度">
            {["配置任务", "确认授权", "执行追溯"].map((title, i) => (
              <li
                key={title}
                aria-current={i === Number(!!task) ? "step" : undefined}
                className={task && i === 0 ? "done" : ""}
              >
                <span>{task && i === 0 ? <Check size={14} /> : i + 1}</span>
                {title}
              </li>
            ))}
          </ol>
        </div>
        <div className="setup-columns">
          <section className="setup-card">
            <h3 className="pane-heading">
              <SlidersHorizontal size={18} />
              {task ? "授权详情" : "任务配置"}
            </h3>
            <form
              className="setup-form"
              onSubmit={(e) => {
                e.preventDefault();
                if (!busy && (task || valid)) send(task ? "confirm" : "new");
              }}
            >
              {!task && (
                <DraftFields
                  draft={draft}
                  setDraft={setDraft}
                  busy={busy}
                  valid={valid}
                />
              )}
              <div className="request-preview">
                <h3>
                  <FileText size={17} />
                  {task ? "原始请求" : "请求预览"}
                </h3>
                <p aria-live="polite">
                  {task?.originalRequest ??
                    (valid
                      ? requestText(draft)
                      : "填写有效预算后即可预览采购请求。")}
                </p>
              </div>
              {task && proposal && (
                <Authorization
                  external={external}
                  proposal={proposal}
                  meeting={meeting}
                  scenario={scenario}
                  setScenario={setScenario}
                  busy={busy}
                />
              )}
              <Button
                type="submit"
                size="lg"
                isDisabled={!task && !valid}
                isPending={busy}
                className="submit"
              >
                {task ? "确认授权并运行" : "生成授权摘要"}
                <ArrowRight size={18} />
              </Button>
            </form>
            {task && <TaskAudit taskId={task.id} pending external={external} />}
            <p className="privacy">
              <LockKeyhole size={14} />
              {import.meta.env.MODE === "demo"
                ? "仅模拟执行，请勿输入真实信息。任务创建 24 小时后自动清理。"
                : task
                  ? meeting
                    ? "仅模拟执行，不会写入真实日历。"
                    : "仅模拟执行，不会产生真实扣款。"
                  : "授权确认后，智能体才会在本地模拟执行。"}
            </p>
          </section>
          <FlowPreview
            external={external}
            key={kind + intent + sources.join(",")}
            meeting={meeting}
            sources={sources}
            intent={intent}
          />
        </div>
      </div>
    </article>
  );
}
