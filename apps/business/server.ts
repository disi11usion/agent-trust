import { site } from "../shared/site";
import { readFileSync } from "node:fs";
import { createPrivateKey } from "node:crypto";
import { base, env } from "../shared/config";
import { listen } from "../shared/listen";
import { createApp } from "./app";

const config = base();
const key = createPrivateKey({
  key: readFileSync(env("BUSINESS_KEY")),
  format: "der",
  type: "pkcs8",
});
const app = createApp({
  ...config,
  key,
  intake: env("INTAKE_URL"),
  runner: env("RUN_URL"),
  entry: env("ENTRY_AGENT"),
  agent: env("RUNNER_AGENT"),
});
site(app, "app");
listen(app.fetch, config.port, process.env.APP_SOCKET);
