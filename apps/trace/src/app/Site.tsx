import { useEffect, useRef } from "react";
import { Link, Outlet, useLocation } from "react-router";
import { SiteNav } from "./SiteNav";
import { ThemeSwitch } from "../../../shared/src/HeaderActions";

/** Shared frame of the explanatory pages. The workbench keeps its own full-height shell. */
export function Site() {
  const { pathname } = useLocation();
  const previous = useRef(pathname);
  const main = useRef<HTMLElement>(null);
  useEffect(() => {
    const heading = main.current?.querySelector("h1");
    document.title = `${heading?.textContent} · AgentTrust`;
    const nav = main.current?.parentElement?.querySelector(".site-nav");
    const page = nav?.querySelector<HTMLElement>("[aria-current]");
    // Narrow screens scroll the page links sideways. Keep the open one in view.
    if (nav && page) nav.scrollLeft = page.offsetLeft - nav.clientWidth / 2;
    if (previous.current === pathname) return;
    previous.current = pathname;
    // Announce the new page to keyboard and screen reader users.
    window.scrollTo(0, 0);
    heading?.focus({ preventScroll: true });
  }, [pathname]);
  return (
    <div className="site">
      <header className="site-header">
        <div className="site-wrap">
          <Link to="/" className="site-brand">
            AgentTrust <small>证据链平台</small>
          </Link>
          <SiteNav />
          <ThemeSwitch />
        </div>
      </header>
      <main ref={main}>
        <Outlet />
      </main>
      <footer className="site-wrap">
        商户、付款和日历都是模拟的，不会产生真实交易。
      </footer>
    </div>
  );
}
