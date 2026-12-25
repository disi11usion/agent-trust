import { NavLink } from "react-router";

const pages = [
  ["/", "首页"],
  ["/cases", "案例"],
  ["/rules", "追溯规则"],
  ["/agents", "智能体"],
  ["/proof", "防篡改"],
  ["/trace", "追溯台"],
];

export function SiteNav() {
  return (
    <nav className="site-nav" aria-label="页面">
      <a href="/app">业务端</a>
      {pages.map(([to, name]) => (
        <NavLink key={to} to={to} end={to === "/"}>
          {name}
        </NavLink>
      ))}
    </nav>
  );
}
