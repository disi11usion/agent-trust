import type { CaseKey } from "../cases/cases";

/** Prices of the built-in mock merchants. The journeys test compares them with real runs. */
type Quote = { merchant: string; price?: number; note: string; unused?: true };
const chosen: Quote = { merchant: "A", price: 486, note: "选中" };
const dearer = (merchant: string): Quote => ({
  merchant,
  price: 498,
  note: "进入比价，更贵",
});

export const guesses: { key: CaseKey; label: string; quotes: Quote[] }[] = [
  {
    key: "normal",
    label: "三家都比过了",
    quotes: [chosen, dearer("B"), dearer("C")],
  },
  {
    key: "missing",
    label: "有一家没报价",
    quotes: [
      chosen,
      { merchant: "B", note: "没有给出报价", unused: true },
      dearer("C"),
    ],
  },
  {
    key: "omit",
    label: "漏用了一份报价",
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

export const roles = [
  {
    name: "编排方和智能体",
    duty: "负责做事",
    items: [
      "决定顺序、并行和重试",
      "询价、比价、提出申请",
      "可能出错，也可能说谎",
    ],
  },
  {
    name: "证据平台",
    duty: "只负责留证和核验",
    items: ["收集、签名、串链", "重建、溯源、对账", "别人来问时，签发一份结论"],
  },
  {
    name: "商户",
    duty: "负责决定和执行",
    items: [
      "执行前向平台查询结论",
      "自己决定接单还是拒绝",
      "保存自己的账本，交回执",
    ],
  },
];

export const capabilities = [
  {
    name: "收集",
    brief: "每次调用留三份说法",
    text: "编排方先登记要调用谁，被调用方签名上报结果，编排方再确认收到了什么。三份说法对得上，这次调用才算数。",
    code: "登记 call-intent\n结果 agent-result\n确认 call-ack\n三份摘要一致 = MATCHED",
  },
  {
    name: "签名",
    brief: "各签各的",
    text: "每个智能体、商户和编排方都有自己的 Ed25519 密钥，只为自己说的话签名。平台核对后写入证据，再签上平台的名字。",
    code: "先验原始字节的签名，再解析内容\n一种消息一种签名类型，不能互换",
  },
  {
    name: "串链",
    brief: "改一处，后面全对不上",
    text: "每条证据的摘要包含上游证据的摘要，所有证据再按先后串成一条历史。",
    code: "node    = SHA-256(正文, 上游摘要)\nhistory = SHA-256(上一个 history, node)",
  },
  {
    name: "重建",
    brief: "不听解释，从头再算",
    text: "平台从数据库读出证据，重算摘要、重新验签，再从结果往回走，找出真正影响它的步骤。",
    code: "从申请反向遍历，得到真正用到的步骤\n其余是拿到了却没用的旁支",
  },
  {
    name: "溯源",
    brief: "每个数字都有出处",
    text: "金额、收款方、数量逐个字段往上追，直到商户的原始报价，或某段不可信的外部文字。",
    code: "amountMinor ← 比价 ← 询价 A ← 原始报价",
  },
  {
    name: "对账",
    brief: "和商户自己的账本比",
    text: "平台读取商户签名的清单，与自己收到的回执逐笔比较，找出漏报和多报。",
    code: "平台收到的回执 ⟷ 商户账本\nMATCH 或具体差异",
  },
];

export const comparisons = [
  [
    "服务",
    "智能体（Agent）",
    "下一步调用什么由模型决定，同样的输入可能走出不同的过程。只看代码，推不出当时发生了什么。",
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
