import { NavLink, useLocation } from "react-router";
export function SiteNav() {
  const agents = useLocation().pathname === "/agents";
  return (
    <nav className="site-nav">
      <NavLink to="/" end className={!agents ? "active" : ""}>
        调用链
      </NavLink>
      <NavLink to="/agents">智能体</NavLink>
    </nav>
  );
}
