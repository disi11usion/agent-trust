import { readFileSync } from "node:fs";
export function env(key: string) {
  const value = process.env[key];
  if (!value) throw new Error("Missing " + key);
  return value;
}
export function base() {
  const token = readFileSync(env("QUERY_TOKEN"), "utf8").trim();
  if (!/^[a-f0-9]{64}$/.test(token)) throw new Error("Invalid query token");
  const traceOrigin = env("TRACE_ORIGIN");
  for (const value of [traceOrigin, env("APP_ORIGIN")]) {
    const url = new URL(value);
    if (
      url.origin !== value ||
      !(
        url.protocol === "https:" ||
        (process.env.DEMO !== "1" &&
          /^http:\/\/(127\.0\.0\.1|localhost):\d+$/.test(value))
      )
    )
      throw Error("Invalid site origin");
  }
  if (traceOrigin === env("APP_ORIGIN"))
    throw Error("Sites must have separate origins");
  return {
    traceOrigin,
    origin: env("APP_ORIGIN"),
    port: Number(env("APP_PORT")),
    query: env("QUERY_URL"),
    demo: process.env.DEMO === "1",
    token,
  };
}
