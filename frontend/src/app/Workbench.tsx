import { lazy, Suspense, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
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
  project,
  views,
  type Task,
  type Graph,
  type Review,
} from "../lib/model";
import { api } from "../lib/api";
import { Shell } from "./Shell";
import {
  Setup,
  Choice,
  meetingRequest,
  PROCUREMENT,
  SCHEDULING,
} from "../features/setup/Setup";
import { Inspector } from "../features/trace/Inspector";
import { Timeline } from "../features/trace/Timeline";

const Canvas = lazy(() => import("../features/trace/Canvas"));
const requestNames: Record<string, string> = {
  PAY: "付款申请",
  CREATE_ORDER: "下单申请",
  BOOK_MEETING: "预订申请",
};

export function Workbench() {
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
  const [domain, setDomain] = useState(PROCUREMENT);
  const [attendees, setAttendees] = useState("ann,bob");
  const [duration, setDuration] = useState("30");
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
  const [field, setField] = useState<string>();
  const path = field ? review?.report.parameterPaths[field] : undefined;
  const visible = graph.data && project(graph.data, review, views[0]);
  const requests =
    graph.data?.events.filter(
      (e) => e.eventType === "EXEC_REQ" || e.eventType === "FAILURE",
    ) ?? [];
  const current = requests.find((e) => e.id === target) ?? requests.at(-1);
  const focus =
    visible?.events.find((e) => e.id === selected) ??
    review?.report.current ??
    current ??
    visible?.events.at(-1);
  const text =
    domain === SCHEDULING
      ? meetingRequest(attendees, duration)
      : "比较" +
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
    setField(undefined);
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
          domain,
        });
        await tasks.refetch();
        setActive(proposal.task.id);
        setScenario("STANDARD");
        create(false);
        reset();
        return;
      }
      if (action === "rebuild") {
        setReview(undefined);
        setField(undefined);
        setView(views[0]);
        const result = await api<Review>(
          "/events/" + current!.id + "/reconstruct",
          {},
        );
        setView(views[0]);
        setField(undefined);
        setReview(result);
        select(result.historicalAssessment?.firstDeviation ?? current!.id);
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
        .filter((e) => e.eventType === "EXEC_REQ" || e.eventType === "FAILURE")
        .at(-1);
      if (last) {
        const result = await api<Review>(
          "/events/" + last.id + "/reconstruct",
          {},
        );
        setReview(result);
        select(result.historicalAssessment?.firstDeviation ?? last.id);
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
  const meeting = task?.domainId === SCHEDULING;
  const compared =
    !meeting &&
    task?.status === "COMPLETED" &&
    !task.paid &&
    !graph.data?.events.some((e) => e.eventType === "EXEC_REQ") &&
    graph.data?.events.at(-1);
  const committed =
    review?.report.taskId === task?.id &&
    review?.report.currentEventId === current?.id &&
    review?.execution.status === "COMMITTED" &&
    review.execution.fullHistoryVerified &&
    review.execution.resource &&
    review.recordedDecisionStatus === "VERIFIED"
      ? review.report.current
      : undefined;
  const booked = meeting && committed?.action === "BOOK_MEETING" && committed;
  function inspect(id: string) {
    select(id);
    if (
      review &&
      graph.data &&
      !project(graph.data, review, view).events.some((e) => e.id === id)
    ) {
      setView(views[0]);
      setField(undefined);
    }
    requestAnimationFrame(() =>
      document
        .getElementById("event-detail")
        ?.scrollIntoView({ block: "start" }),
    );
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
      verifiedAction={committed?.action}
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
            domain,
            setDomain,
            attendees,
            setAttendees,
            duration,
            setDuration,
          }}
        />
      ) : (
        <>
          <article className="workspace">
            <div className="trace-toolbar">
              <div className="trace-context">
                <span>{meeting ? "会议排期" : "采购比价"}</span>
                <code>#{task.id.slice(0, 8)}</code>
                {review && (
                  <span>
                    因果节点 {review.report.causalNodes.length} · 旁支{" "}
                    {review.report.sideBranches.length}
                  </span>
                )}
              </div>
              <h2>
                {review?.report.root?.output.request ?? task.originalRequest}
              </h2>
              {booked && (
                <p className="confirmation">
                  已预订 · {booked.output.attendees.replaceAll(",", "、")}{" "}
                  {booked.output.start}～{booked.output.end}
                </p>
              )}
              {meeting && task.status === "COMPLETED" && !booked && (
                <p className="tip">预订结果尚未核验</p>
              )}
              {compared ? (
                <p className="confirmation">
                  比价完成 · 商户 {compared.output.merchantId}　¥
                  {(Number(compared.output.amountMinor) / 100).toFixed(2)}
                  ，未下单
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
                    <div className="confirmation waiting">
                      <b>待人工确认</b>
                      {approval ? (
                        <>
                          <p>
                            商户 {approval.values.merchantId} · 机械键盘{" "}
                            {approval.values.productId} ×{" "}
                            {approval.values.quantity}，收款方{" "}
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
                            (e.eventType === "FAILURE"
                              ? "调用失败 · " + e.agentId
                              : (requestNames[e.action] ?? e.action)),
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
                    {waiting &&
                      current?.eventType === "EXEC_REQ" &&
                      current.schemaVersion === 2 && (
                        <Button
                          variant="outline"
                          isDisabled={busy}
                          onPress={() => operation.mutate("revoke")}
                        >
                          撤销授权
                        </Button>
                      )}
                    {task.status === "RUNNING" &&
                      current?.eventType === "EXEC_REQ" &&
                      current.schemaVersion === 2 &&
                      current?.action === "PAY" && (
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
                  disabled={
                    (!review ||
                      review.report.reconstructionStatus === "INVALID") &&
                    v !== views[0]
                  }
                  onClick={() => {
                    setField(undefined);
                    setView(v);
                  }}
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
                    path={path}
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
              events={visible?.events ?? []}
              selected={focus?.id}
              select={inspect}
            />
          </article>
          {visible && (
            <Inspector
              key={review?.report.currentEventId ?? task.id}
              graph={visible}
              review={review}
              event={focus}
              field={field}
              trace={(name) => {
                setField(name);
                setView(name === "maximumBudget" ? views[0] : "参数血缘");
                expand(true);
                select(current?.id);
                requestAnimationFrame(() =>
                  document
                    .getElementById("parameter-paths")
                    ?.scrollIntoView({ block: "start" }),
                );
              }}
              select={(id) => {
                if (!path?.includes(id)) {
                  setField(undefined);
                  setView(views[0]);
                }
                expand(true);
                inspect(id);
              }}
            />
          )}
        </>
      )}
    </Shell>
  );
}
