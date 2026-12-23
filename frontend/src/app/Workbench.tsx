import { Button } from "@heroui/react";
import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useLocation, useNavigate, useParams } from "react-router";
import { Plus, FileClock, ArrowRight } from "lucide-react";
import {
  type Agent,
  type View,
  type Permit,
  api,
  deliver,
} from "../protocol/model";
import { demo } from "../protocol/plugin";
import { Consent, Directory } from "../protocol/Consent";
import { Report } from "../protocol/Report";
import { cases, isCase } from "../features/cases/cases";

export function Workbench() {
  const { id, key } = useParams();
  const navigate = useNavigate(),
    location = useLocation(),
    query = useQueryClient();
  const examples = demo?.examples ?? [];
  const index = isCase(key)
    ? examples.findIndex((e) => e.fixture === cases[key].scenario)
    : location.hash === "#wrong"
      ? 1
      : location.hash === "#omission"
        ? 2
        : 0;
  const [choice, choose] = useState(Math.max(0, index));
  const [text, edit] = useState(examples[index]?.text ?? "");
  const [busy, working] = useState(false),
    [error, fail] = useState("");
  const [search, filter] = useState("");
  const agents = useQuery({
    queryKey: ["agents"],
    queryFn: () => api<Agent[]>("agents"),
    refetchInterval: 60000,
  });
  const tasks = useQuery({
    queryKey: ["tasks"],
    queryFn: () => api<{ id: string; originalRequest: string }[]>("tasks"),
  });
  const view = useQuery({
    queryKey: ["view", id],
    enabled: !!id,
    queryFn: () => api<View>("tasks/" + id + "/intent-view"),
    refetchInterval: (q) => (q.state.data?.state === "RUNNING" ? 1000 : false),
  });
  const v = view.isError ? undefined : view.data;
  useEffect(() => {
    fail("");
    document.querySelector<HTMLElement>(".desk60 h1")?.focus();
  }, [id, v?.version]);
  async function submit(operation: () => Promise<Permit | void>) {
    working(true);
    fail("");
    try {
      const permit = await operation();
      if (permit) {
        await deliver(permit);
        if (!id)
          navigate("/workbench/" + permit.taskId, {
            state: { fixture: examples[choice]?.fixture },
          });
      }
      await query.invalidateQueries({ queryKey: ["tasks"] });
      if (id) await view.refetch();
    } catch (e) {
      fail((e as Error).message);
    } finally {
      working(false);
    }
  }
  const d = v?.declarations.at(-1);
  const agentsList = agents.data ?? [];
  const selected = examples[choice];
  return (
    <div className="desk60">
      <aside className="library">
        <Link className="new60" to="/workbench">
          <Plus size={17} />
          新建任务
        </Link>
        <h2>
          <FileClock size={17} />
          任务历史
        </h2>
        <input
          aria-label="搜索任务"
          placeholder="搜索原文或编号"
          value={search}
          onChange={(e) => filter(e.target.value)}
        />
        {tasks.data
          ?.filter((t) => (t.originalRequest + t.id).includes(search))
          .map((t) => (
            <Link
              aria-current={t.id === id ? "page" : undefined}
              key={t.id}
              to={"/workbench/" + t.id}
            >
              <small>#{t.id.slice(0, 8)}</small>
              <span>{t.originalRequest}</span>
            </Link>
          ))}
        {!tasks.data?.length && <small>当前浏览器暂无任务</small>}
      </aside>
      <div className="reading">
        {(error || view.error || agents.error) && (
          <p role="alert" className="bad">
            {error || view.error?.message || agents.error?.message}
          </p>
        )}
        {!id ? (
          <>
            <h1 tabIndex={-1}>{isCase(key) ? cases[key].name : "新建任务"}</h1>
            <p>平台先保存原文。入口智能体给出理解和建议授权，由你确认。</p>
            <section>
              {selected && (
                <div className="duo">
                  <label>
                    演示场景
                    <select
                      value={selected.group}
                      onChange={(e) => {
                        const i = examples.findIndex(
                          (x) => x.group === e.target.value,
                        );
                        choose(i);
                        edit(examples[i].text);
                      }}
                    >
                      <option>采购</option>
                      <option>排期</option>
                    </select>
                  </label>
                  <label>
                    演示条件
                    <select
                      value={choice}
                      onChange={(e) => {
                        const i = Number(e.target.value);
                        choose(i);
                        edit(examples[i].text);
                      }}
                    >
                      {examples.map(
                        (x, i) =>
                          x.group === selected.group && (
                            <option key={i} value={i}>
                              {x.label}
                            </option>
                          ),
                      )}
                    </select>
                  </label>
                </div>
              )}
              <label>
                用户原文
                <textarea
                  rows={4}
                  maxLength={2000}
                  value={text}
                  onChange={(e) => edit(e.target.value)}
                />
              </label>
              <div className="head60">
                <small>仅使用模拟资料 · {text.length} / 2000</small>
                <Button
                  isDisabled={busy || !text.trim()}
                  onPress={() =>
                    submit(() =>
                      api<Permit>("tasks", { originalRequest: text }),
                    )
                  }
                >
                  查看入口声明
                  <ArrowRight size={16} />
                </Button>
              </div>
            </section>
            <Directory agents={agentsList} />
          </>
        ) : !v ? null : !v.version ? (
          <Consent
            view={v}
            agents={agentsList}
            busy={busy}
            leave={() => navigate("/workbench")}
            confirm={() =>
              submit(() =>
                api<Permit>("tasks/" + id + "/confirm", {
                  version: d?.declaration.version,
                  declarationDigest: d?.digest,
                  fixture: location.state?.fixture ?? "STANDARD",
                }),
              )
            }
          />
        ) : (
          <Report
            v={v}
            agents={agentsList}
            busy={busy}
            refresh={() => void view.refetch()}
            revoke={() =>
              submit(() =>
                api<void>("tasks/" + id + "/revoke", { version: v.version }),
              )
            }
            again={(p) =>
              submit(() =>
                api<Permit>("events/" + p.id + "/confirm", {
                  requestHash: p.requestHash,
                }),
              )
            }
          />
        )}
        {busy && <p role="status">正在提交…</p>}
      </div>
    </div>
  );
}
