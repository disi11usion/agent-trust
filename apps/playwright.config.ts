import config from "./external/playwright.config";
export default {
  ...config,
  testDir: ".",
  testMatch: ["**/external/*.spec.ts", "**/e2e/*.spec.ts"],
};
