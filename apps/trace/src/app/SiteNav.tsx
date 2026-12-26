import { Box, Workflow } from "lucide-react";
import { Link, useLocation } from "react-router";
export const traceReturn = (from: unknown) =>
  typeof from === "string" && /^\/[a-f\d-]*(\?|$)/i.test(from) ? from : "/";
export function SiteNav() {
  const { pathname, search, state } = useLocation();
  const agents = pathname === "/agents";
  const back = traceReturn(state?.trace);
  return (
    <nav className="site-nav">
      <Link
        to={agents ? back : "/"}
        aria-current={!agents ? "page" : undefined}
      >
        <Workflow />
        调用链
      </Link>
      <Link
        to="/agents"
        state={{ trace: agents ? back : pathname + search }}
        aria-current={agents ? "page" : undefined}
      >
        <Box />
        智能体
      </Link>
    </nav>
  );
}
