import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";
import { runProxy } from "./runProxy.mjs";

export default defineConfig(({ mode }) => ({
  plugins: [
    react(),
    tailwind(),
    {
      name: "local-orchestrator",
      configureServer(server) {
        server.middlewares.use(
          runProxy(Number(process.env.STACK_RUN_PORT ?? 19101)),
        );
      },
    },
  ],
  server: {
    host: "127.0.0.1",
    proxy: {
      "/api":
        "http://127.0.0.1:" +
        Number(process.env.STACK_API_PORT ?? (mode === "e2e" ? 18081 : 8080)),
    },
  },
}));
