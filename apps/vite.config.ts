import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";
import { resolve } from "node:path";

export default defineConfig(({ mode }) => {
  const business = mode === "business";
  const ui = business || mode === "trace";
  const port = business
    ? (process.env.STACK_API_PORT ?? 8080)
    : (process.env.STACK_TRACE_PORT ?? 19111);
  return {
    root: ui ? mode : ".",
    publicDir: resolve("shared/public"),
    plugins: [react(), tailwind()],
    server: {
      host: "127.0.0.1",
      port: business ? 5173 : 5174,
      strictPort: true,
      proxy: {
        [business ? "^/api(/|$)" : "^/trace-api(/|$)"]:
          "http://127.0.0.1:" + port,
        [business ? "^/trace-api(/|$)" : "^/api(/|$)"]: { bypass: () => false },
      },
    },
  };
});
