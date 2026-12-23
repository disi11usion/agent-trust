import { defineConfig } from "@playwright/test";

if (!process.env.E57_UI_PORT)
  throw Error("Run scripts/e57-browser.py with the isolated test stack");
export default defineConfig({
  testDir: ".",
  workers: 1,
  expect: { timeout: 15000 },
  use: {
    channel: "chrome",
    baseURL: "http://127.0.0.1:" + process.env.E57_UI_PORT,
    viewport: { width: 1440, height: 960 },
  },
});
