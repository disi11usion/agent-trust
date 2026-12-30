import { defineConfig } from "@playwright/test";

if (!process.env.STACK_UI_PORT)
  throw Error("Set the UI port of the isolated local stack");
export default defineConfig({
  testDir: ".",
  testMatch: ["**/external/*.spec.ts", "**/e2e/*.spec.ts"],
  workers: 1,
  expect: { timeout: 15000 },
  use: {
    channel: "chrome",
    baseURL: "http://127.0.0.1:" + process.env.STACK_UI_PORT,
    viewport: { width: 1440, height: 960 },
  },
});
