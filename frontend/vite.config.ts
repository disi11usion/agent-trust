import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwind from "@tailwindcss/vite";

export default defineConfig(({ mode }) => ({
  plugins: [react(), tailwind()],
  server: {
    host: "127.0.0.1",
    proxy: {
      "/api":
        mode === "e2e" ? "http://127.0.0.1:18081" : "http://127.0.0.1:8080",
    },
  },
}));
