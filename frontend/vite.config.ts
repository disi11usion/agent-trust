import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";

export default defineConfig(({ mode }) => ({
  plugins: [react(), tailwind()],
  server: {
    host: "127.0.0.1",
    proxy: {
      "/api":
        "http://127.0.0.1:" +
        Number(process.env.STACK_API_PORT ?? (mode === "e2e" ? 18081 : 8080)),
    },
  },
}));
