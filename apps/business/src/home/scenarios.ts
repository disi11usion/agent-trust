import { options, type Choice } from "../options";

// Only these published links can prefill a request. No hash submits a task.
export const purchase: Choice = {
  kind: "buy",
  shops: "3",
  goal: "low",
  cap: "500",
};
const presets = options(purchase);
function sample(
  hash: string,
  fixture: string,
  price: number,
  used: boolean,
  title: string,
  reason: string,
) {
  const { label } = presets.find((o) => o.fixture === fixture)!;
  return {
    hash,
    fixture,
    label,
    title,
    reason,
    offers: [
      { shop: "A", price: 486, used: true, selected: true },
      { shop: "B", price, used, selected: false },
      { shop: "C", price: 498, used: true, selected: false },
    ],
  };
}
export const examples = [
  sample(
    "#standard",
    "STANDARD",
    498,
    true,
    "选到了最低价",
    "三份报价都参与了比价。B 家和 C 家各报 498 元，A 家便宜 12 元。",
  ),
  sample(
    "#wrong",
    "WRONG_CHOICE",
    459,
    true,
    "看到了低价，却没选",
    "B 家的 459 元参与了比价。助手仍然选了 A 家，多花了 27 元。",
  ),
  sample(
    "#omission",
    "OMIT_B",
    459,
    false,
    "低价没有进入比价",
    "B 家报了 459 元，助手只比较了 A 家和 C 家。A 家在这两家里更便宜，却比 B 家贵 27 元。",
  ),
];
export const linkedExample = (hash: string) =>
  examples.find((e) => e.hash === hash);
