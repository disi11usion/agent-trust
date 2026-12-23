import { expect, test } from "vitest";
import { inspect, samples, seal } from "./chain";

const edited = samples.with(2, "B 家报价 499 元");

test("an untouched chain passes both checks", async () => {
  const rows = await inspect(await seal(samples), samples, false);
  expect(rows.every((r) => r.hashValid && r.signatureValid)).toBe(true);
});

test("an edited record breaks its own hash and every later one", async () => {
  const rows = await inspect(await seal(samples), edited, false);
  expect(rows.map((r) => r.hashValid)).toEqual([
    true,
    true,
    false,
    false,
    false,
  ]);
  // The stored signatures still cover the original hashes.
  expect(rows.every((r) => r.signatureValid)).toBe(true);
});

test("recomputed hashes match but cannot be signed again", async () => {
  const rows = await inspect(await seal(samples), edited, true);
  expect(rows.every((r) => r.hashValid)).toBe(true);
  expect(rows.map((r) => r.signatureValid)).toEqual([
    true,
    true,
    false,
    false,
    false,
  ]);
});
