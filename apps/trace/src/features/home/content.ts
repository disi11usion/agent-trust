import type { CaseKey } from "../../../../shared/src/cases";

/** Prices of the built-in mock merchants. The journeys test compares them with real runs. */
type Quote = { merchant: string; price?: number; note: string; unused?: true };
const chosen: Quote = { merchant: "A", price: 486, note: "选中" };
const dearer = (merchant: string): Quote => ({
  merchant,
  price: 498,
  note: "进入比价，更贵",
});

export const guesses: {
  key: CaseKey;
  label: string;
  opinion: string;
  quotes: Quote[];
}[] = [
  {
    key: "normal",
    label: "三家都比过了",
    opinion: "选的就是最低价",
    quotes: [chosen, dearer("B"), dearer("C")],
  },
  {
    key: "missing",
    label: "有一家没报价",
    opinion: "有一家没有报价",
    quotes: [
      chosen,
      { merchant: "B", note: "签名上报：没有报价", unused: true },
      dearer("C"),
    ],
  },
  {
    key: "omit",
    label: "漏用了一份报价",
    opinion: "漏用了更低的报价",
    quotes: [
      chosen,
      {
        merchant: "B",
        price: 459,
        note: "有记录，但没有进入比价",
        unused: true,
      },
      dearer("C"),
    ],
  },
];

/** What the trace conclusion names, and what is only listed. Neither side judges the purchase. */
export const findings = [
  ["签名无效，记录被改过", "证据不可信"],
  ["转交时改了金额或收款方", "参数偏移"],
  ["做了你没授权的事，或超出上限", "越权"],
  ["调用了，却没人上报结果", "证据缺口"],
];
export const facts = [
  ["没有选最低价", "给出候选和选择"],
  ["拿到报价却没有用", "列为未引用"],
  ["说好要问三家，只问了两家", "列出计划差异"],
  ["金额算得对不对", "列出算式和来源"],
];

export const journey = [
  [
    "登记自己",
    "每个智能体先交一份签名的自我说明：我会做什么，结果里每个字段从哪来。",
  ],
  ["保存原话", "你的要求一字不改地存下来，证据链平台不解读。"],
  ["说明理解", "入口智能体写明它的理解和需要的权限，由你确认。"],
  ["边做边留证", "每次调用都有登记、结果和确认三份签名。"],
  ["查完再执行", "商户先查调用链追溯结论，再自己决定接不接单。"],
];

export const comparisons = [
  [
    "服务",
    "智能体（Agent）",
    "下一步调用什么由模型决定，同样的输入可能走出不同的过程。只看代码，推不出当时发生了什么。",
  ],
  [
    "接口文档",
    "自描述契约",
    "文档写错了没人知道。这里的契约有签名，证据链平台拿它逐个字段核对实际结果。",
  ],
  [
    "调用链追踪",
    "证据链",
    "追踪记录由各服务自己写，可以漏写或改写。这里每一方都要签名，还要互相对得上。",
  ],
  [
    "SQL 注入",
    "提示注入",
    "模型可能把网页里的文字当成指令。要查清关键字段到底来自哪里。",
  ],
];
