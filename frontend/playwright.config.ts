import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./e2e",
  use: {
    channel: "chrome",
    baseURL: "http://127.0.0.1:5175",
    viewport: { width: 1440, height: 960 },
  },
  webServer: [
    {
      command:
        "cd ../backend && java -jar target/agent-trust-0.1.0-SNAPSHOT.jar --server.port=18081 --agenttrust.keys=ephemeral-test '--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test'",
      url: "http://127.0.0.1:18081/actuator/health",
    },
    {
      command: "bun run dev --mode e2e --port 5175 --strictPort",
      url: "http://127.0.0.1:5175",
    },
  ],
});
