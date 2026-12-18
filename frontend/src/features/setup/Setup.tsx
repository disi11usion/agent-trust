import {
  Button,
  InputGroup,
  Label,
  Radio,
  RadioGroup,
  TextField,
} from "@heroui/react";
import {
  ArrowRight,
  CalendarClock,
  Check,
  FileText,
  LockKeyhole,
  SlidersHorizontal,
  ShoppingCart,
} from "lucide-react";
import { FlowPreview } from "./FlowPreview";
import type { Task, Proposal } from "../../lib/model";

import { Choice } from "../../lib/Choice";
import { Authorization } from "./Authorization";
import { PROCUREMENT, SCHEDULING, requestText, type Draft } from "./draft";

const intentions = {
  PURCHASE_PRODUCT: "按预算购买最低价商品",
  SEARCH_PRODUCT: "仅查询和比价",
  UNRESOLVED: "合理就行，购买前由我确认",
};
const domains = {
  [PROCUREMENT]: {
    title: "采购比价",
    hint: "机械键盘询价",
    Icon: ShoppingCart,
  },
  [SCHEDULING]: {
    title: "会议排期",
    hint: "查询日程与预订",
    Icon: CalendarClock,
  },
};
const groups: Record<string, string> = {
  "ann,bob": "ann、bob",
  "ann,bob,cai": "ann、bob、cai",
  "bob,cai,dan": "bob、cai、dan",
};
const durations: Record<string, string> = { "30": "30 分钟", "60": "60 分钟" };

export function Setup({
  task,
  proposal,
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
  busy: boolean;
  send: (action: "confirm" | "new") => void;
  scenario: string;
  setScenario: (s: string) => void;
}) {
  const { domain, attendees, duration, count, mode, budget } = draft;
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
                <RadioGroup
                  aria-label="任务类型"
                  className="shops domains"
                  value={domain}
                  onChange={(domain) => setDraft({ ...draft, domain })}
                  isDisabled={busy}
                >
                  <Label>任务类型</Label>
                  <div className="shop-options">
                    {Object.entries(domains).map(([id, d]) => (
                      <Radio key={id} value={id} className="shop">
                        <Radio.Content>
                          <span className="domain-icon">
                            <d.Icon size={21} />
                          </span>
                          <span>
                            {d.title}
                            <small>{d.hint}</small>
                          </span>
                          <Radio.Control>
                            <Radio.Indicator />
                          </Radio.Control>
                        </Radio.Content>
                      </Radio>
                    ))}
                  </div>
                </RadioGroup>
              )}
              {!task && meeting && (
                <>
                  <Choice
                    label="参会人"
                    value={attendees}
                    change={(attendees) => setDraft({ ...draft, attendees })}
                    options={groups}
                    busy={busy}
                  />
                  <Choice
                    label="会议时长"
                    value={duration}
                    change={(duration) => setDraft({ ...draft, duration })}
                    options={durations}
                    busy={busy}
                  />
                </>
              )}
              {!task && !meeting && (
                <>
                  <RadioGroup
                    aria-label="必要报价来源"
                    className="shops merchants"
                    value={count}
                    onChange={(count) => setDraft({ ...draft, count })}
                    isDisabled={busy}
                  >
                    <Label>必要报价来源</Label>
                    <div className="shop-options">
                      {["两", "三"].map((n) => (
                        <Radio key={n} value={n} className="shop">
                          <Radio.Content>
                            <span>
                              {n}家商户
                              <small>
                                {n === "两" ? "A / B" : "A / B / C"}
                              </small>
                            </span>
                            <Radio.Control>
                              <Radio.Indicator />
                            </Radio.Control>
                          </Radio.Content>
                        </Radio>
                      ))}
                    </div>
                  </RadioGroup>
                  <div className="scope-fields">
                    <Choice
                      label="任务意图"
                      value={mode}
                      change={(mode) => setDraft({ ...draft, mode })}
                      options={intentions}
                      busy={busy}
                    />
                    {mode === "PURCHASE_PRODUCT" && (
                      <TextField
                        value={budget}
                        onChange={(budget) => setDraft({ ...draft, budget })}
                        isDisabled={busy}
                        isInvalid={!valid}
                        className="budget"
                      >
                        <Label>最高预算（元）</Label>
                        <InputGroup>
                          <InputGroup.Prefix>¥</InputGroup.Prefix>
                          <InputGroup.Input
                            inputMode="numeric"
                            aria-describedby={
                              !valid ? "budget-error" : undefined
                            }
                          />
                          <InputGroup.Suffix>CNY</InputGroup.Suffix>
                        </InputGroup>
                        {!valid && (
                          <p role="alert" className="bad" id="budget-error">
                            请输入 1 至 9,999,999 之间的整数金额。
                          </p>
                        )}
                      </TextField>
                    )}
                  </div>
                </>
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
            <p className="privacy">
              <LockKeyhole size={14} />
              {task
                ? meeting
                  ? "仅模拟执行，不会写入真实日历。"
                  : "仅模拟执行，不会产生真实扣款。"
                : "授权确认后，智能体才会在本地模拟执行。"}
            </p>
          </section>
          <FlowPreview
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
