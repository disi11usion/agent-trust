import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";
import { resolve } from "node:path";

export default defineConfig(({ command, mode }) => {
  const build = command === "build";
  const root = mode === "business" ? "business" : "trace";
  return {
    root: build ? root : ".",
    base: build ? (root === "business" ? "/app/" : "/trace/") : "/",
    publicDir: resolve("shared/public"),
    plugins: [
      react(),
      tailwind(),
      {
        name: "split-entrypoints",
        transformIndexHtml: {
          order: "pre",
          handler(html) {
            return build
              ? html.replace("/" + root + "/src/main.tsx", "/src/main.tsx")
              : html;
          },
        },
        configureServer(server) {
          server.middlewares.use((req, _res, next) => {
            const path = req.url?.split("?")[0] ?? "";
            if (
              req.method === "GET" &&
              !path.includes(".") &&
              !path.startsWith("/@") &&
              !/^\/(?:api|trace-api|run)\//.test(path)
            )
              req.url = /^\/app(?:\/|$)/.test(path)
                ? "/business/index.html"
                : "/trace/index.html";
            next();
          });
        },
      },
    ],
    server: {
      host: "127.0.0.1",
      proxy: {
        "/api": "http://127.0.0.1:" + (process.env.STACK_API_PORT ?? 8080),
        "/trace-api":
          "http://127.0.0.1:" + (process.env.STACK_TRACE_PORT ?? 19111),
      },
    },
  };
});
