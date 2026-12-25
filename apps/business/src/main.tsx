import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  BrowserRouter,
  Route,
  Routes,
  Link,
  NavLink,
  useLocation,
  useNavigate,
  useParams,
  Navigate,
} from "react-router";
import { Button } from "@heroui/react";
import { useEffect } from "react";
import { NewTask } from "./NewTask";
import { Orders } from "./Orders";
import { Review } from "./Review";
import { Result } from "./Result";
import { Rules } from "./features/rules/Rules";
import { Proof } from "./features/proof/Proof";
import { useAgents, useTask } from "./useTask";
import "./style.css";

function Business() {
  const { id } = useParams(),
    { state } = useLocation(),
    navigate = useNavigate();
  const task = useTask(id),
    agents = useAgents();
  const { view, error, busy } = task;
  const last = view?.events.at(-1);
  const latest = ["ROOT", "REQUEST"].includes(last?.eventType ?? "")
    ? undefined
    : view?.declarations.at(-1);
  function submit(text: string, fixture: string) {
    void task.ask(text, (p) =>
      navigate("/" + p.taskId, { state: { fixture } }),
    );
  }
  return (
    <>
      {(error || agents.error) && (
        <p className="notice" role="alert" data-tone="bad">
          {error || agents.error?.message}
          {task.retry && (
            <Button variant="outline" isDisabled={busy} onPress={task.retry}>
              重试转交原凭证
            </Button>
          )}
        </p>
      )}
      {!id ? (
        <NewTask busy={busy} submit={submit} />
      ) : view ? (
        <>
          {(!view.version ||
            !latest ||
            (!latest.authorizationEventId && latest.expands)) &&
            (latest ? (
              <Review
                view={view}
                agents={agents.data ?? []}
                busy={busy || !agents.data}
                confirm={() => void task.confirm(state?.fixture ?? "STANDARD")}
              />
            ) : (
              <section>
                <p>等待入口声明。凭证过期后可以重新转交。</p>
                <Button
                  isDisabled={busy || !!task.retry}
                  onPress={() => void task.renew()}
                >
                  续发声明凭证
                </Button>
              </section>
            ))}
          {!!view.version && <Result task={task} view={view} />}
        </>
      ) : (
        <Button variant="outline" onPress={task.refresh}>
          刷新结果
        </Button>
      )}
      {busy && <p role="status">正在提交…</p>}
    </>
  );
}
function Legacy() {
  const { id } = useParams(),
    { pathname, search } = useLocation();
  useEffect(() => {
    if (pathname === "/agents") return location.replace("/api/directory");
    const fields = new URLSearchParams();
    if (id) fields.set("task", id);
    const event = new URLSearchParams(search).get("event");
    if (event) fields.set("event", event);
    location.replace("/api/handoff?" + fields);
  }, [id, pathname, search]);
  return <p>正在打开追溯台…</p>;
}
function Site() {
  const { pathname } = useLocation();
  useEffect(() => {
    window.scrollTo(0, 0);
    document.querySelector("main")?.focus({ preventScroll: true });
  }, [pathname]);
  return (
    <div className="site">
      <div className="demo-banner">
        <p className="site-wrap">
          演示网站，用来模拟用户怎么使用智能体。商户、付款和日历都是模拟的，不会真的下单或扣款。
        </p>
      </div>
      <header className="site-header">
        <div className="site-wrap">
          <Link className="site-brand" to="/">
            帮办
          </Link>
          <nav className="site-nav">
            {[
              ["/", "提交需求"],
              ["/orders", "我的订单"],
              ["/rules", "追溯规则"],
              ["/proof", "防篡改"],
            ].map(([path, label]) => (
              <NavLink key={path} to={path}>
                {label}
              </NavLink>
            ))}
          </nav>
        </div>
      </header>
      <main className="site-wrap business" tabIndex={-1}>
        <Routes>
          <Route
            path="/orders"
            element={
              <>
                <h1>我的订单</h1>
                <Orders />
              </>
            }
          />
          <Route path="/rules" element={<Rules />} />
          <Route path="/proof" element={<Proof />} />
          <Route path="/cases/*" element={<Navigate replace to="/" />} />
          <Route path="/app/:id?" element={<OldOrder />} />
          {["/trace/:id?", "/workbench/:id?", "/agents"].map((path) => (
            <Route key={path} path={path} element={<Legacy />} />
          ))}
          <Route path="/:id?" element={<Business />} />
          <Route path="*" element={<Navigate replace to="/" />} />
        </Routes>
      </main>
    </div>
  );
}
function OldOrder() {
  return <Navigate replace to={"/" + (useParams().id ?? "")} />;
}
const client = new QueryClient({
  defaultOptions: {
    queries: { retry: false, gcTime: 0, refetchOnWindowFocus: true },
  },
});
createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={client}>
    <BrowserRouter>
      <Site />
    </BrowserRouter>
  </QueryClientProvider>,
);
