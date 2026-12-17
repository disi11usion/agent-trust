import {
  Button,
  Card,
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
  Fingerprint,
  ShieldCheck,
  ShoppingCart,
  Store,
} from "lucide-react";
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
    hint: "比较商户报价后下单付款",
    Icon: ShoppingCart,
  },
  [SCHEDULING]: {
    title: "会议排期",
    hint: "查询日程后预订最早共同空闲时段",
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

// An original keyboard diagram for the purchase form. It represents no execution data.
function KeyboardArt() {
  const rows = [
    [1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2],
    [1.5, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.5],
    [1.75, 1, 1, 1, 1, 1, 1, 1, 1, 2.25],
    [2.25, 1, 1, 1, 1, 1, 1, 1, 1, 1.75],
    [1.25, 1.25, 1.25, 4.5, 1.25, 1.25, 1.25],
  ];
  return (
    <svg viewBox="0 0 260 146" className="keyboard-art" aria-hidden="true">
      <defs>
        <pattern
          id="blueprint"
          width="16"
          height="16"
          patternUnits="userSpaceOnUse"
        >
          <path d="M16 0H0V16" fill="none" stroke="#c5d6fe" strokeWidth=".8" />
        </pattern>
      </defs>
      <g stroke="#92adf9" fill="none" strokeWidth="1.2">
        <path
          d="M20 78h35l25 15h107l35-20h21M45 32h26l23 12M178 106h25l13 9h18"
          strokeDasharray="4 4"
        />
        {[
          [20, 78],
          [45, 32],
          [243, 73],
          [234, 115],
        ].map(([x, y]) => (
          <circle key={x} cx={x} cy={y} r={3} fill="white" />
        ))}
      </g>
      <g transform="matrix(.92 .32 -.78 .5 78 5)">
        <rect
          x="-24"
          y="-15"
          width="208"
          height="106"
          rx="12"
          fill="url(#blueprint)"
          opacity=".6"
        />
        <rect
          x="5"
          y="15"
          width="166"
          height="76"
          rx="9"
          fill="#9cb9ff"
          opacity=".28"
        />
        <rect
          y="10"
          width="166"
          height="76"
          rx="9"
          fill="#94aff6"
          stroke="#5177e3"
        />
        <rect
          x="-3"
          y="4"
          width="166"
          height="76"
          rx="9"
          fill="#d7e5ff"
          stroke="#5177e3"
        />
        {rows.map((row, y) =>
          row.map((units, x) => {
            const accent =
              (y === 0 && x === 0) ||
              (y === 2 && x === 9) ||
              (y === 4 && x === 3);
            const width = units * 13 - 2;
            return (
              <g
                key={y + "-" + x}
                transform={`translate(${row.slice(0, x).reduce((sum, n) => sum + n, 0) * 13} ${y * 13 + 5})`}
              >
                <rect
                  x="2"
                  y="4"
                  width={width}
                  height="11"
                  rx="2.3"
                  fill={accent ? "#2449bc" : "#aac2fa"}
                  stroke="#6587e0"
                  strokeWidth=".8"
                />
                <rect
                  width={width}
                  height="11"
                  rx="2.3"
                  fill={accent ? "#436cef" : "#fff"}
                  stroke="#6186ec"
                  strokeWidth=".85"
                />
                {y < 4 && (
                  <path
                    d="M3 4h3"
                    stroke={accent ? "#fff" : "#92acf1"}
                    strokeWidth="1.2"
                  />
                )}
              </g>
            );
          }),
        )}
      </g>
    </svg>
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
  return (
    <article className="setup">
      <div className="setup-inner">
        <ol className="steps" aria-label="任务进度">
          {["设置任务", "确认授权", "追溯执行"].map((title, i) => (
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
        <Card className="setup-card">
          <Card.Header className="setup-heading">
            <Card.Title aria-level={2}>
              {task
                ? "确认任务授权"
                : meeting
                  ? "新建排期任务"
                  : "新建比价任务"}
            </Card.Title>
            <Card.Description>
              {task
                ? meeting
                  ? "核对参会人和时长，选择本次模拟输入。"
                  : "核对采购条件，选择本次模拟输入。"
                : meeting
                  ? "选择参会人和时长，在 09:00～18:00 内预订最早的共同空闲时段。"
                  : "选择报价来源和授权范围，比较机械键盘的到手价。"}
            </Card.Description>
            {!meeting && <KeyboardArt />}
          </Card.Header>
          <Card.Content>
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
                  className="shops"
                  value={domain}
                  onChange={setDomain}
                  isDisabled={busy}
                >
                  <Label>任务类型</Label>
                  <div className="shop-options">
                    {Object.entries(domains).map(([id, d]) => (
                      <Radio key={id} value={id} className="shop">
                        <Radio.Content>
                          <d.Icon size={20} />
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
                    className="shops"
                    value={count}
                    onChange={setCount}
                    isDisabled={busy}
                  >
                    <Label>必要报价来源</Label>
                    <div className="shop-options">
                      {["两", "三"].map((n) => (
                        <Radio key={n} value={n} className="shop">
                          <Radio.Content>
                            <Store size={20} />
                            <span>
                              {n}家商户
                              <small>{n === "两" ? "A、B" : "A、B、C"}</small>
                            </span>
                            <Radio.Control>
                              <Radio.Indicator />
                            </Radio.Control>
                          </Radio.Content>
                        </Radio>
                      ))}
                    </div>
                  </RadioGroup>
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
                          aria-describedby={!valid ? "budget-error" : undefined}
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
          </Card.Content>
        </Card>
        <p className="privacy">
          <Fingerprint size={16} />
          {task
            ? meeting
              ? "仅模拟执行，不会写入真实日历。"
              : "仅模拟执行，不会产生真实扣款。"
            : "确认授权后才会运行 Agent，所有操作均在本地模拟。"}
        </p>
      </div>
    </article>
  );
}
