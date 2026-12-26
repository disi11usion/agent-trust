import { AgentIcon } from "./AgentIcon";
import { Search, ChevronRight, CornerUpLeft, X } from "lucide-react";
import { Link, useLocation, useSearchParams } from "react-router";
import { useState, useLayoutEffect, useRef } from "react";
import { useAgents } from "../../protocol/useTask";
import { groups } from "./describe";
import { actionName } from "../../../../shared/src/words";
import { Full, Description } from "./Description";
import { traceReturn } from "../../app/SiteNav";

export function Signer({ id, label }: { id: string; label: string }) {
  const [params, set] = useSearchParams();
  return (
    <button
      className="jump signer"
      onClick={() => {
        params.set("agent", id);
        set(params, { preventScrollReset: true });
      }}
    >
      {label}
    </button>
  );
}
export function Agents() {
  const { data, error } = useAgents();
  const [params, update] = useSearchParams();
  const [term, search] = useState("");
  const { state } = useLocation();
  const keyword = term.trim().toLowerCase();
  const matched = groups(
    (error ? [] : (data ?? [])).filter((a) =>
      [
        a.agentId,
        a.displayName,
        a.description,
        ...Object.keys(a.actions),
        ...Object.keys(a.actions).map(actionName),
      ]
        .join(" ")
        .toLowerCase()
        .includes(keyword),
    ),
  );
  const items = matched.flatMap(([, list]) => list);
  const id = params.get("agent");
  const selected = id ? items.find((a) => a.agentId === id) : items[0];
  const back = traceReturn(state?.trace);
  return (
    <section className="directory site-wrap">
      <div className="catalog-title">
        <div>
          <h1>
            智能体自描述 {data && !error && <small>{data.length} 个身份</small>}
          </h1>
          <p>名称和说明由智能体签名自报。当前登记不替代历史授权冻结的契约。</p>
        </div>
        <Link to={back}>
          <CornerUpLeft />
          返回调用链
        </Link>
      </div>
      {error ? (
        <p role="alert">{error.message}</p>
      ) : !data ? (
        <p role="status">正在读取登记…</p>
      ) : (
        <div className="catalog">
          <aside className="roster">
            <label>
              <Search />
              <input
                aria-label="搜索名称、身份或动作"
                placeholder="搜索名称、身份或动作"
                value={term}
                onChange={(e) => {
                  search(e.target.value);
                  if (id) update({}, { replace: true, state });
                }}
              />
              {term && (
                <button aria-label="清空搜索" onClick={() => search("")}>
                  <X />
                </button>
              )}
            </label>
            <div>
              {matched.map(([group, list]) => (
                <section key={group}>
                  <h3>
                    {group} · {list.length}
                  </h3>
                  {list.map((a) => (
                    <button
                      key={a.agentId}
                      className="signer"
                      aria-label={a.displayName || a.agentId}
                      aria-pressed={a === selected}
                      onClick={() =>
                        update(
                          { agent: a.agentId },
                          { state, preventScrollReset: true, replace: !!id },
                        )
                      }
                    >
                      <AgentIcon id={a.agentId} />
                      <span>
                        <b>{a.displayName || "未填写"}</b>
                        <small>{a.agentId}</small>
                        <small className="self-description">
                          {a.description || "未填写"}
                        </small>
                      </span>
                      <ChevronRight />
                    </button>
                  ))}
                </section>
              ))}
              {!items.length && <p>没有匹配的智能体</p>}
            </div>
          </aside>
          <article className="profile" key={selected?.agentId}>
            {selected ? (
              <>
                <Description agent={selected} />
                <Full agent={selected} />
              </>
            ) : (
              <p>未找到这份登记，请选择其他身份。</p>
            )}
          </article>
        </div>
      )}
    </section>
  );
}
export function AgentDrawer() {
  const [params, set] = useSearchParams();
  const { pathname, state } = useLocation();
  const [desktop, resize] = useState(innerWidth >= 950);
  useLayoutEffect(() => {
    const change = () => resize(innerWidth >= 950);
    window.addEventListener("resize", change);
    return () => window.removeEventListener("resize", change);
  }, []);
  const id = params.get("agent");
  if (pathname === "/agents" && desktop) return null;
  return id ? (
    <Details
      id={id}
      close={() => {
        params.delete("agent");
        set(params, { replace: true, preventScrollReset: true, state });
      }}
    />
  ) : null;
}
function Details({ id, close }: { id: string; close: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  const { data, error } = useAgents();
  const link = useLocation();
  const source = new URLSearchParams(link.search);
  source.delete("agent");
  const agent = !error && data?.find((a) => a.agentId === id);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    const prev = document.activeElement;
    dialog.showModal();
    return () => {
      dialog.close();
      if (prev instanceof HTMLElement) prev.focus({ preventScroll: true });
    };
  }, []);
  return (
    <dialog
      ref={ref}
      aria-label="智能体自描述"
      onCancel={(e) => {
        e.preventDefault();
        close();
      }}
      onClick={(e) => {
        if (
          e.target === ref.current &&
          e.clientX < e.currentTarget.getBoundingClientRect().left
        )
          close();
      }}
    >
      <button className="choice" onClick={close}>
        关闭
      </button>
      <p>名称和说明由智能体自报，平台不核实。</p>
      {agent ? (
        <>
          {link.pathname !== "/agents" && (
            <Link
              className="agent-page-link"
              state={{ trace: link.pathname + "?" + source }}
              to={"/agents?agent=" + encodeURIComponent(id)}
            >
              在智能体页查看
            </Link>
          )}
          <Description agent={agent} />
          <Full agent={agent} />
        </>
      ) : (
        <p>{error?.message ?? (data ? "未找到这份登记" : "正在读取…")}</p>
      )}
    </dialog>
  );
}
