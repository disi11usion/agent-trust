import { lazy, Suspense, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  QueryClient,
  QueryClientProvider,
  useMutation,
  useQuery,
} from "@tanstack/react-query";
import { Button, Spinner } from "@heroui/react";
import {
  ScanLine,
  Maximize2,
  Minimize2,
  CreditCard,
  ShieldOff,
} from "lucide-react";
import {
  approvalCandidate,
  views,
  type Task,
  type Graph,
  type Review,
} from "./model";
import { Shell } from "./Shell";
import { Setup, Choice } from "./Setup";
import { DiagnosticsPanel, markers, type Diagnostics } from "./Diagnostics";
import { Inspector } from "./Inspector";
import { Timeline } from "./Timeline";
import "@xyflow/react/dist/style.css";
import "./style.css";

const Canvas = lazy(() => import("./Canvas"));
const query = new QueryClient({
  defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
});
async function api<T>(path: string, body?: object): Promise<T> {
  const response = await fetch(
    "/api" + path,
    body
      ? {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        }
      : {},
  );
  if (!response.ok)
    throw Error("请求失败（" + response.status + "），请检查服务和任务状态。");
  const text = await response.text();
  return JSON.parse(text || "null");
}

function Workbench() {
  const [active, setActive] = useState<string>();
  const [target, setTarget] = useState<string>();
  const [selected, select] = useState<string>();
  const [view, setView] = useState(views[0]);
  const [expanded, expand] = useState(false);
  const [review, setReview] = useState<Review>();
  const [creating, create] = useState(false);
  const [scenario, setScenario] = useState("STANDARD");
  const [count, setCount] = useState("三");
  const [mode, setMode] = useState("PURCHASE_PRODUCT");
  const [budget, setBudget] = useState("500");
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<Task[]>("/tasks"),
  });
  const task = tasks.data?.find((t) => t.id === active) ?? tasks.data?.[0];
  const graph = useQuery({
    queryKey: ["graph", task?.id],
    enabled: !!task,
    queryFn: () => api<Graph>("/tasks/" + task!.id + "/graph"),
  });
  const [reference, setReference] = useState("none");
  const snapshot = graph.data?.events.at(-1)?.historyHash;
  const diagnostics = useQuery({
    queryKey: [
      "diagnostics",
      task?.id,
      snapshot,
      reference,
      graph.dataUpdatedAt,
    ],
    enabled: !!task && !!snapshot && !graph.data?.proposal && !creating,
    placeholderData: (previous, oldQuery) =>
      oldQuery?.queryKey[1] === task?.id &&
      oldQuery?.queryKey[2] === snapshot &&
      oldQuery?.queryKey[4] === graph.dataUpdatedAt
        ? previous
        : undefined,
    queryFn: () =>
      api<Diagnostics>(
        "/tasks/" +
          task!.id +
          "/diagnostics" +
          (reference === "none" ? "" : "?reference=" + reference),
      ),
  });
  const analysis =
    diagnostics.isPlaceholderData && diagnostics.data
      ? {
          ...diagnostics.data,
          baselineComparison: { status: "LOADING", differences: [] },
        }
      : diagnostics.data;
  const requests =
    graph.data?.events.filter((e) => e.eventType === "EXEC_REQ") ?? [];
  const current = requests.find((e) => e.id === target) ?? requests.at(-1);
  const focus =
    graph.data?.events.find((e) => e.id === selected) ??
    current ??
    graph.data?.events.at(-1);
  const text =
    "比较" +
    count +
    "家商户，" +
    (mode === "SEARCH_PRODUCT"
      ? "仅查询同款机械键盘价格"
      : mode === "UNRESOLVED"
        ? "同款机械键盘，合理就行"
        : "购买最低价的同款机械键盘，预算" + budget + "元");
  const waiting = task?.status === "WAITING_APPROVAL";
  const approval =
    waiting && review?.report.currentEventId === current?.id
      ? approvalCandidate(review)
      : undefined;
  function reset(id?: string) {
    setReview(undefined);
    setReference("none");
    expand(false);
    setTarget(id);
    select(id);
    setView(views[0]);
  }
  const operation = useMutation({
    mutationFn: async (action: string) => {
      if (action === "new") {
        const proposal = await api<{ task: Task }>("/tasks", {
          originalRequest: text,
        });
        await tasks.refetch();
        setActive(proposal.task.id);
        setScenario("STANDARD");
        create(false);
        reset();
        return;
      }
      if (action === "rebuild") {
        const result = await api<Review>(
          "/events/" + current!.id + "/reconstruct",
          {},
        );
        await graph.refetch();
        setReview(result);
        select(result.historicalAssessment.firstDeviation ?? current!.id);
        return;
      }
      const path =
        action === "execute"
          ? "/events/" + current!.id + "/execute"
          : "/tasks/" + task!.id + "/" + action;
      await api(
        path,
        action === "confirm"
          ? { version: graph.data!.proposal!.version, inputs: scenario }
          : action === "approve"
            ? approval!.confirmation
            : action === "revoke"
              ? { version: current!.authorizationVersion }
              : {},
      );
      reset();
      const [{ data }] = await Promise.all([graph.refetch(), tasks.refetch()]);
      const last = data?.events
        .filter((e) => e.eventType === "EXEC_REQ")
        .at(-1);
      if (last) {
        const result = await api<Review>(
          "/events/" + last.id + "/reconstruct",
          {},
        );
        setReview(result);
        select(result.historicalAssessment.firstDeviation ?? last.id);
      }
    },
  });
  const busy = operation.isPending;
  const error = operation.error ?? tasks.error ?? graph.error;
  const pending = task?.status === "PENDING_CONFIRMATION";
  const setup = creating || !task || pending;
  const revoked = graph.data?.events.some(
    (e) =>
      e.eventType === "REVOKE" &&
      e.authorizationVersion === current?.authorizationVersion,
  );
  const compared =
    task?.status === "COMPLETED" && !task.paid && graph.data?.events.at(-1);
  function inspect(id: string) {
    select(id);
    const inspector = document.getElementById("evidence");
    if (inspector) inspector.scrollTop = 0;
    if (window.matchMedia("(max-width: 1000px)").matches) {
      document.getElementById("evidence")?.focus({ preventScroll: true });
      document.getElementById("evidence")?.scrollIntoView({ block: "start" });
    }
  }
  function navigate(id?: string) {
    if (id) setActive(id);
    setScenario("STANDARD");
    create(!id);
    reset();
    operation.reset();
  }
  return (
    <Shell
      tasks={tasks.data ?? []}
      current={creating ? undefined : task?.id}
      busy={busy}
      navigate={navigate}
    >
      {error && (
        <div className="error" role="alert">
          {error.message}
          <Button
            size="sm"
            variant="ghost"
            onPress={() => {
              operation.reset();
              void tasks.refetch();
              if (task) void graph.refetch();
            }}
          >
            刷新数据
          </Button>
        </div>
      )}
      {tasks.isPending || (pending && !creating && graph.isPending) ? (
        <div className="loading">
          <Spinner aria-label="加载任务" />
        </div>
      ) : setup ? (
        <Setup
          task={!creating && pending ? task : undefined}
          proposal={!creating ? graph.data?.proposal : null}
          mode={mode}
          setMode={setMode}
          busy={busy || (!!pending && !creating && !graph.data?.proposal)}
          send={operation.mutate}
          {...{
            count,
            setCount,
            budget,
            setBudget,
            scenario,
            setScenario,
            text,
          }}
        />
      ) : (
        <>
          <article className="workspace">
            <div className="trace-toolbar">
              <h2>{task.originalRequest}</h2>
              {compared ? (
                <p className="confirmation">
                  比价完成 · 商户 {compared.output.merchantId}　¥
                  {(Number(compared.output.amountMinor) / 100).toFixed(2)} ·
                  未下单
                </p>
              ) : (
                <>
                  {current?.authorizationVersion === 2 &&
                    current.action === "PAY" &&
                    task.status === "RUNNING" &&
                    !revoked && (
                      <p className="confirmation">
                        v2 下单重验已通过，等待模拟付款。选择 v1
                        下单申请可回查原始裁决。
                      </p>
                    )}
                  {waiting && (
                    <div className="confirmation">
                      <b>待人工确认</b>
                      {approval ? (
                        <>
                          <p>
                            商户 {approval.values.merchantId} · 机械键盘{" "}
                            {approval.values.productId} ×{" "}
                            {approval.values.quantity} · 收款方{" "}
                            {approval.values.payee}
                          </p>
                          <p>
                            授权 v2 将替换 v1，预算为 {approval.values.currency}{" "}
                            {(
                              Number(approval.values.amountMinor) / 100
                            ).toFixed(2)}
                            。有效期 1
                            小时，重新比价通过后下单，限一次模拟付款。
                          </p>
                        </>
                      ) : (
                        <p>
                          {review
                            ? "无法确认，请检查授权时效和证据。"
                            : "请先重建调用链，核对报价和授权。"}
                        </p>
                      )}
                    </div>
                  )}
                  <div className="actions">
                    <Choice
                      label="关键执行事件"
                      compact
                      options={Object.fromEntries(
                        requests.map((e) => [
                          e.id,
                          "#" +
                            e.eventNo +
                            " v" +
                            e.authorizationVersion +
                            " " +
                            (e.action === "PAY" ? "付款申请" : "下单申请"),
                        ]),
                      )}
                      value={current?.id ?? ""}
                      busy={busy}
                      change={(id) => reset(id)}
                    />
                    <Button
                      isPending={busy && operation.variables === "rebuild"}
                      isDisabled={!current || busy}
                      onPress={() => operation.mutate("rebuild")}
                    >
                      <ScanLine size={16} />
                      重建调用链
                    </Button>
                    {approval && (
                      <Button
                        isDisabled={busy}
                        onPress={() => operation.mutate("approve")}
                      >
                        确认购买并重验
                      </Button>
                    )}
                    {waiting && current && (
                      <Button
                        variant="outline"
                        isDisabled={busy}
                        onPress={() => operation.mutate("revoke")}
                      >
                        撤销授权
                      </Button>
                    )}
                    {task.status === "RUNNING" && current?.action === "PAY" && (
                      <>
                        <Button
                          variant="secondary"
                          isDisabled={busy}
                          onPress={() => operation.mutate("execute")}
                        >
                          <CreditCard size={16} />
                          {revoked ? "检验撤销拦截" : "执行模拟付款"}
                        </Button>
                        {!revoked && (
                          <Button
                            className="bad"
                            variant="ghost"
                            isDisabled={busy}
                            onPress={() => operation.mutate("revoke")}
                          >
                            <ShieldOff size={16} />
                            撤销授权
                          </Button>
                        )}
                      </>
                    )}
                  </div>
                </>
              )}
            </div>
            <nav className="views" aria-label="图形视图">
              {views.map((v) => (
                <button
                  key={v}
                  aria-pressed={view === v}
                  disabled={!review && v !== views[0]}
                  onClick={() => setView(v)}
                >
                  {v}
                </button>
              ))}
            </nav>
            <div className="plot">
              {graph.data && (
                <Suspense fallback={<Spinner aria-label="加载画布" />}>
                  <Canvas
                    key={task.id}
                    graph={graph.data}
                    review={review}
                    view={view}
                    select={inspect}
                    selected={focus?.id}
                    expanded={expanded}
                  />
                </Suspense>
              )}
              <Button
                size="sm"
                className="expand"
                variant="outline"
                onPress={() => expand(!expanded)}
              >
                {expanded ? <Minimize2 size={15} /> : <Maximize2 size={15} />}
                {expanded ? "按委托折叠" : "展开全部事件"}
              </Button>
              <a className="jump" href="#evidence">
                查看证据 ↓
              </a>
            </div>
            <Timeline
              labels={markers(analysis)}
              events={graph.data?.events ?? []}
              selected={focus?.id}
              select={inspect}
            />
          </article>
          {graph.data && (
            <Inspector
              graph={graph.data}
              review={review}
              event={focus}
              select={select}
            >
              {analysis &&
              (!analysis.snapshot || analysis.snapshot === snapshot) ? (
                <DiagnosticsPanel
                  data={analysis}
                  graph={graph.data}
                  jump={(id) => {
                    setView(views[0]);
                    expand(true);
                    select(id);
                  }}
                  tasks={(tasks.data ?? []).filter(
                    (t) => t.id !== task.id && t.status === "COMPLETED",
                  )}
                  reference={reference}
                  change={setReference}
                />
              ) : (
                <p className="tip">
                  {diagnostics.isError
                    ? "诊断读取失败"
                    : analysis
                      ? "任务已更新，请刷新后再查看"
                      : "正在核验证据…"}
                </p>
              )}
            </Inspector>
          )}
        </>
      )}
    </Shell>
  );
}

createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={query}>
    <Workbench />
  </QueryClientProvider>,
);
