import { InputGroup, Label, Radio, RadioGroup, TextField } from "@heroui/react";
import { CalendarClock, ShoppingCart } from "lucide-react";
import { Choice } from "../../lib/Choice";
import { PROCUREMENT, SCHEDULING, type Draft } from "./draft";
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

export function DraftFields({
  draft,
  setDraft,
  busy,
  valid,
}: {
  draft: Draft;
  setDraft: (draft: Draft) => void;
  busy: boolean;
  valid: boolean;
}) {
  const { domain, attendees, duration, count, mode, budget } = draft;

  return (
    <>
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
      {domain === SCHEDULING ? (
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
      ) : (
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
                      <small>{n === "两" ? "A / B" : "A / B / C"}</small>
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
          </div>
        </>
      )}
    </>
  );
}
