import { readdirSync, readFileSync } from "node:fs";
import assert from "node:assert/strict";
for (const [site, required, excluded] of [
  ["business", /WRONG_CHOICE/, /react-flow__node|追溯起点|trace-report\?/],
  [
    "trace",
    /react-flow__node/,
    /WRONG_CHOICE|REPRICE_ON_APPROVAL|选的就是最低价|没有选最低价|不是最早时段|选的就是最早时段|演示判断|模拟智能体的表现/,
  ],
]) {
  const dir = site + "/dist/assets/";
  const code = readdirSync(dir)
    .filter((f) => f.endsWith(".js"))
    .map((f) => readFileSync(dir + f, "utf8"))
    .join("");
  assert(required.test(code), site + " is missing its main feature");
  assert(!excluded.test(code), site + " contains " + code.match(excluded)?.[0]);
}
