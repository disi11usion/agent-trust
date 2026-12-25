import { readFileSync } from "node:fs";
export function env(key: string) {
  const value = process.env[key];
  if (!value) throw new Error("Missing " + key);
  return value;
}
export function base() {
  const token = readFileSync(env("QUERY_TOKEN"), "utf8").trim();
  if (!/^[a-f0-9]{64}$/.test(token)) throw new Error("Invalid query token");
  return {
    origin: env("APP_ORIGIN"),
    port: Number(env("APP_PORT")),
    query: env("QUERY_URL"),
    demo: process.env.DEMO === "1",
    token,
  };
}
