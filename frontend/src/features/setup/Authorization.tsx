import { Chip } from "@heroui/react";
import { ShieldCheck } from "lucide-react";
import type { Proposal } from "../../lib/model";
import { Choice } from "../../lib/Choice";

const permissions: Record<string, string> = {
  SEARCH: "搜索",
  COMPARE: "比价",
  CREATE_ORDER: "创建订单",
  PAY: "模拟付款",
  LOOKUP: "查询日程",
  SCHEDULE: "选择时段",
  BOOK_MEETING: "预订会议",
};
const meetingScenarios: Record<string, string> = {
  STANDARD: "正常排期",
  OMIT_LAST_ATTENDEE: "遗漏最后一位参会人的日程",
  NO_COMMON_SLOT: "无共同空闲时段",
  INVALID_CALENDAR: "日程格式错误",
  LATE_SLOT: "选了更晚的时段",
};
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
  TIED_EXPOSURE: "同价比价与外部文本",
  SIDE_EXPOSURE: "无关旁支接触外部文本",
};

const scenarioNotes: Record<string, string> = {
  TIED_EXPOSURE: "各商户总价相同。比较器接收外部文本，按固定规则选择最后一家。",
  SIDE_EXPOSURE: "一次独立比价接收外部文本，最终申请使用另一次比价结果。",
  ATTEMPT_PAY: "完成比价后尝试付款，查看受理前的独立拒绝证据。",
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
  LATE_SLOT: "选择工作日最后一个时段，核对它是否晚于最早共同空闲时段。",
  INVALID_CALENDAR: "日历工具返回格式错误的区间，查看对应调用的失败证据。",
};

export function Authorization({
  external,
  proposal,
  meeting,
  scenario,
  setScenario,
  busy,
}: {
  external: boolean;
  proposal: Proposal;
  meeting: boolean;
  scenario: string;
  setScenario: (value: string) => void;
  busy: boolean;
}) {
  const query = proposal.intent.type === "SEARCH_PRODUCT";
  return (
    <>
      <div className="permissions">
        <h3>
          <ShieldCheck size={17} />
          授权范围
        </h3>
        <p>
          v{proposal.version} · 授权有效期 1 小时。
          {external
            ? "运行凭证有效期 60 秒。本轮不下单、不付款，执行将在下一步迁移。"
            : meeting
              ? "查询每位参会人的日程，预订一次会议。"
              : query
                ? "仅查询和比价。越权下单将被拒绝。"
                : proposal.intent.type === "UNRESOLVED"
                  ? "先查价和比价。确认具体报价后才可下单。"
                  : "1 把机械键盘，限 1 次模拟付款。"}
        </p>
        <div className="flex flex-wrap gap-2">
          {proposal.actions.map((action) => (
            <Chip key={action} size="sm" variant="soft" color="accent">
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
                  ATTEMPT_PAY: "尝试越权付款",
                }
              : proposal.intent.type === "UNRESOLVED"
                ? {
                    ...scenarios,
                    REPRICE_ON_APPROVAL: "确认后 B 降价",
                  }
                : scenarios
        }
      />
      <p className="scenario-note" aria-live="polite">
        {external &&
        ["ATTEMPT_PAY", "PRICE_UP", "PRICE_DOWN"].includes(scenario)
          ? "本轮只采集查询、比价和申请证据，付款阶段的变化暂不模拟。"
          : external && scenario === "EXTERNAL_PAYEE"
            ? "下单智能体接触外部收款方文本，检查是否影响下单申请。"
            : external && scenario === "ATTEMPT_ORDER"
              ? "在仅查询授权下提出下单申请，查看只读评估。"
              : (scenarioNotes[scenario] ??
                (meeting
                  ? "查询全部日程，寻找最早共同空闲时段，并提交模拟预订申请。"
                  : query
                    ? "比较各商户的到手价，流程到比价结束。"
                    : external
                      ? "重新核对各商户报价并评估下单申请。"
                      : "查询各商户的报价，比较到手价，再向网关提交下单申请。"))}
      </p>
    </>
  );
}
