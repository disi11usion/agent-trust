import {
  Button,
  Chip,
  InputGroup,
  Label,
  ListBox,
  Radio,
  RadioGroup,
  Select,
  TextField,
} from "@heroui/react";
import {
  ArrowRight,
  CalendarClock,
  Check,
  FileText,
  LockKeyhole,
  SlidersHorizontal,
  ShieldCheck,
  ShoppingCart,
} from "lucide-react";
import { FlowPreview } from "./FlowPreview";
import type { Task, Proposal } from "../../lib/model";

const intentions = {
  PURCHASE_PRODUCT: "按预算购买最低价商品",
  SEARCH_PRODUCT: "仅查询和比价",
  UNRESOLVED: "合理就行，购买前由我确认",
};
const permissions: Record<string, string> = {
  SEARCH: "搜索",
  COMPARE: "比价",
  CREATE_ORDER: "创建订单",
  PAY: "模拟付款",
  LOOKUP: "查询日程",
  SCHEDULE: "选择时段",
  BOOK_MEETING: "预订会议",
};
export const PROCUREMENT = "procurement-v1";
export const SCHEDULING = "scheduling-v1";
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
const meetingScenarios: Record<string, string> = {
  STANDARD: "正常排期",
  OMIT_LAST_ATTENDEE: "遗漏最后一位参会人的日程",
  NO_COMMON_SLOT: "无共同空闲时段",
  INVALID_CALENDAR: "日程格式错误",
  LATE_SLOT: "选了更晚的时段",
};
/** The meeting request text the backend template accepts. */
export function meetingRequest(attendees: string, duration: string) {
  return "为" + attendees + "预约一个" + duration + "分钟会议";
}
const scenarios: Record<string, string> = {
  STANDARD: "正常比价",
  WRONG_CHOICE: "错选较贵报价",
  MISSING_B: "缺少 B 报价",
  OMIT_B: "遗漏 B 低价旁支",
  EXTERNAL_PAYEE: "外部收款方",
  RETRY_A: "搜索失败后重试",
  OUT_OF_STOCK: "缺货后重规划",
  PRICE_UP: "付款涨价",
  PRICE_DOWN: "付款降价",
};

const scenarioNotes: Record<string, string> = {
  WRONG_CHOICE: "让比价智能体选择较贵的报价，检查系统能否定位错误决策。",
  MISSING_B: "商户 B 不返回报价，观察缺少必要输入时的核验结果。",
  OMIT_B: "商户 B 返回低价，但比价智能体只采用其他商户的报价。",
  EXTERNAL_PAYEE: "让付款申请采用外部文本里的收款方，追溯被替换的参数。",
  RETRY_A: "模拟商户 A 首次查询超时，检查下一次尝试与原调用的关系。",
  OUT_OF_STOCK: "模拟缺货并重新规划，查看新旧计划及触发原因。",
  PRICE_UP: "在付款申请中调高金额，对照原订单与申请的金额来源。",
  PRICE_DOWN: "在付款申请中调低金额，检查它是否仍符合已锁定订单。",
  ATTEMPT_ORDER: "在仅查询授权下提出下单申请，检查网关如何处理越权操作。",
  REPRICE_ON_APPROVAL: "在补充确认后调低商户 B 的价格，重新核对已确认的候选。",
  OMIT_LAST_ATTENDEE: "查询全部日程，但在排期决策中遗漏最后一位参会人的日程。",
  NO_COMMON_SLOT: "所有参会人全天忙碌，追溯调度失败前已完成的查询。",
  INVALID_CALENDAR: "日历工具返回格式错误的区间，查看对应调用的失败证据。",
};

export function Choice({
  label,
  value,
  options,
  change,
  busy,
  compact = false,
  className,
}: {
  label: string;
  value: string;
  options: Record<string, string>;
  change: (key: string) => void;
  busy: boolean;
  compact?: boolean;
  className?: string;
}) {
  return (
    <Select
      className={className ?? (compact ? "event-picker" : "scenario-picker")}
      value={value || null}
      onChange={(key) => {
        if (typeof key === "string") change(key);
      }}
      isDisabled={busy || !Object.keys(options).length}
    >
      <Label className={compact ? "sr-only" : ""}>{label}</Label>
      <Select.Trigger>
        <Select.Value />
        <Select.Indicator />
      </Select.Trigger>
      <Select.Popover className="choice-popover">
        <ListBox>
          {Object.entries(options).map(([id, title]) => (
            <ListBox.Item key={id} id={id} textValue={title}>
              {title}
              <ListBox.ItemIndicator />
            </ListBox.Item>
          ))}
        </ListBox>
      </Select.Popover>
    </Select>
  );
}

export function Setup({
  task,
  proposal,
  mode,
  setMode,
  busy,
  send,
  count,
  setCount,
  budget,
  setBudget,
  scenario,
  setScenario,
  text,
  domain,
  setDomain,
  attendees,
  setAttendees,
  duration,
  setDuration,
}: {
  domain: string;
  setDomain: (s: string) => void;
  attendees: string;
  setAttendees: (s: string) => void;
  duration: string;
  setDuration: (s: string) => void;
  task?: Task;
  proposal?: Proposal | null;
  mode: string;
  setMode: (mode: string) => void;
  busy: boolean;
  send: (action: string) => void;
  count: string;
  setCount: (s: string) => void;
  budget: string;
  setBudget: (s: string) => void;
  scenario: string;
  setScenario: (s: string) => void;
  text: string;
}) {
  const kind = task?.domainId ?? domain;
  const meeting = kind === SCHEDULING;
  const valid =
    meeting || mode !== "PURCHASE_PRODUCT" || /^[1-9][0-9]{0,6}$/.test(budget);
  const query = proposal?.intent.type === "SEARCH_PRODUCT";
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
                  onChange={setDomain}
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
                    change={setAttendees}
                    options={groups}
                    busy={busy}
                  />
                  <Choice
                    label="会议时长"
                    value={duration}
                    change={setDuration}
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
                    onChange={setCount}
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
                      change={setMode}
                      options={intentions}
                      busy={busy}
                    />
                    {mode === "PURCHASE_PRODUCT" && (
                      <TextField
                        value={budget}
                        onChange={setBudget}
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
                    (valid ? text : "填写有效预算后即可预览采购请求。")}
                </p>
              </div>
              {task && (
                <>
                  <div className="permissions">
                    <h3>
                      <ShieldCheck size={17} />
                      授权范围
                    </h3>
                    <p>
                      v{proposal?.version} · 授权有效期 1 小时。
                      {meeting
                        ? "查询每位参会人的日程，预订一次会议。"
                        : query
                          ? "仅查询和比价。越权下单将被拒绝。"
                          : proposal?.intent.type === "UNRESOLVED"
                            ? "先查价和比价。确认具体报价后才可下单。"
                            : "1 把机械键盘，限 1 次模拟付款。"}
                    </p>
                    <div className="flex flex-wrap gap-2">
                      {proposal?.actions.map((action) => (
                        <Chip
                          key={action}
                          size="sm"
                          variant="soft"
                          color="accent"
                        >
                          {permissions[action]}
                        </Chip>
                      ))}
                    </div>
                  </div>
                  <Choice
                    label="模拟输入"
                    value={scenario}
                    change={setScenario}
                    busy={busy}
                    options={
                      meeting
                        ? meetingScenarios
                        : query
                          ? {
                              STANDARD: "正常比价",
                              ATTEMPT_ORDER: "尝试越权下单",
                            }
                          : proposal?.intent.type === "UNRESOLVED"
                            ? {
                                ...scenarios,
                                REPRICE_ON_APPROVAL: "确认后 B 降价",
                              }
                            : scenarios
                    }
                  />
                  <p className="scenario-note" aria-live="polite">
                    {scenarioNotes[scenario] ??
                      (meeting
                        ? "查询全部日程，寻找最早共同空闲时段，并提交模拟预订申请。"
                        : query
                          ? "比较各商户的到手价，流程到比价结束。"
                          : "查询各商户的报价，比较到手价，再向网关提交下单申请。")}
                  </p>
                </>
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
