import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { Workbench } from "./app/Workbench";
import "@xyflow/react/dist/style.css";
import "./style.css";

const query = new QueryClient({
  defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
});

createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={query}>
    <Workbench />
  </QueryClientProvider>,
);
