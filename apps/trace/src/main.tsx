import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter } from "react-router";
import { Pages } from "./app/Pages";
import "@xyflow/react/dist/style.css";
import "./style.css";

const query = new QueryClient({
  defaultOptions: {
    queries: { retry: false, gcTime: 0, refetchOnWindowFocus: true },
  },
});

if (
  location.pathname === "/" &&
  ["#standard", "#wrong", "#omission"].includes(location.hash)
)
  location.replace("/app" + location.hash);
createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={query}>
    <BrowserRouter>
      <Pages />
    </BrowserRouter>
  </QueryClientProvider>,
);
