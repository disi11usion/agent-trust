import { createRoot } from "react-dom/client";
import {
  QueryClient,
  QueryClientProvider,
  useQuery,
} from "@tanstack/react-query";
import {
  BrowserRouter,
  Route,
  Routes,
  useParams,
  useNavigate,
  useLocation,
  Link,
} from "react-router";
import { Button } from "@heroui/react";
import { ThemeSwitch } from "../../shared/src/HeaderActions";
import { Consent } from "../../shared/src/Consent";
import { cases, isCase } from "../../shared/src/cases";
import { api } from "./api";
import { NewTask } from "./NewTask";
import { useAgents, useTask } from "./useTask";
import { Result } from "./Result";
import "./style.css";

function Recent() {
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<{ id: string; originalRequest: string }[]>("tasks"),
  });
  return (
    <section className="recent">
      <h2>最近提交</h2>
      {tasks.error ? (
        <p role="alert">{tasks.error.message}</p>
      ) : tasks.data?.length ? (
        tasks.data.slice(0, 8).map((t) => (
          <Link key={t.id} to={"/app/" + t.id}>
            {t.originalRequest}
            <small>查看结果</small>
          </Link>
        ))
      ) : (
        <p className="muted">当前浏览器暂无任务</p>
      )}
    </section>
  );
}
function Business() {
  const { id } = useParams();
  const { state, search } = useLocation();
  const name = new URLSearchParams(search).get("case") ?? "";
  const example = isCase(name) ? cases[name] : undefined;
  const navigate = useNavigate();
  const task = useTask(id),
    agents = useAgents();
  const { view, error, busy } = task;
  function submit(text: string, fixture?: string) {
    void task.ask(text, ({ taskId }) =>
      navigate("/app/" + taskId + search, { state: { fixture } }),
    );
  }
  const last = view?.events.at(-1);
  const waitingForDeclaration =
    last?.eventType === "REQUEST" || last?.eventType === "ROOT";
  const latest = waitingForDeclaration ? undefined : view?.declarations.at(-1);
  const pending = latest && !latest.authorizationEventId && latest.expands;
  return (
    <>
      <header className="site-header">
        <div className="site-wrap">
          <a href="/" className="site-brand">
            AgentTrust <small>业务端</small>
          </a>
          <nav className="site-nav">
            <Link to="/app">提交需求</Link>
            <a href="/trace">追溯台</a>
          </nav>
          <ThemeSwitch />
        </div>
      </header>
      <main className="business">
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
          <>
            {example ? (
              <section className="panel">
                <h1>{example.name}</h1>
                <p>{example.request}</p>
                <Button
                  onPress={() => submit(example.request, example.scenario)}
                  isDisabled={busy}
                >
                  交给入口智能体
                </Button>
              </section>
            ) : (
              <NewTask busy={busy} submit={submit} />
            )}
            <Recent />
          </>
        ) : view ? (
          <>
            {!view.version || pending || waitingForDeclaration ? (
              <>
                <h1>核对声明与授权</h1>
                {latest ? (
                  <Consent
                    view={view}
                    agents={agents.data ?? []}
                    busy={busy || !agents.data}
                    confirm={() =>
                      task.confirm(
                        state?.fixture ?? example?.scenario ?? "STANDARD",
                      )
                    }
                  >
                    <Link to="/app">放弃</Link>
                  </Consent>
                ) : (
                  <section className="panel">
                    <p>等待入口声明。凭证过期后可以重新转交。</p>
                    <Button
                      isDisabled={busy || !!task.retry}
                      onPress={() => void task.renew()}
                    >
                      续发声明凭证
                    </Button>
                  </section>
                )}
              </>
            ) : null}
            {!!view.version && (
              <Result
                task={task}
                view={view}
                example={example ? name : undefined}
              />
            )}
          </>
        ) : (
          <Button variant="outline" onPress={task.refresh}>
            刷新结果
          </Button>
        )}
        {busy && <p role="status">正在提交…</p>}
      </main>
    </>
  );
}
const client = new QueryClient({
  defaultOptions: {
    queries: { retry: false, gcTime: 0, refetchOnWindowFocus: true },
  },
});
createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={client}>
    <div className="site business-site">
      <BrowserRouter>
        <Routes>
          <Route path="/app/:id?" element={<Business />} />
        </Routes>
      </BrowserRouter>
    </div>
  </QueryClientProvider>,
);
