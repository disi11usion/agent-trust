import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { type Agent, type Permit, type View } from "../../shared/src/model";
import { api, deliver, HandoffError } from "./api";

export const useAgents = () =>
  useQuery({
    queryKey: ["agents"],
    queryFn: () => api<Agent[]>("agents"),
    refetchInterval: 60000,
  });

/** One task and the signed steps a person can take on it. */
export function useTask(id?: string) {
  const client = useQueryClient();
  const [busy, working] = useState(false);
  const [error, fail] = useState("");
  // Keep the original envelope in this tab only. Never reconstruct it from report fields.
  const [failed, setFailed] = useState<{
    permit: Permit;
    message: string;
    retryable: boolean;
  }>();
  const [now, tick] = useState(Date.now);
  const query = useQuery({
    queryKey: ["view", id],
    enabled: !!id,
    queryFn: () => api<View>("tasks/" + id + "/intent-view"),
    refetchInterval: ({ state }) =>
      state.data?.state === "RUNNING"
        ? 1000
        : state.data?.version && state.data.state === "PENDING"
          ? 2000
          : 10000,
  });
  // Evidence that fails verification must not leave an earlier conclusion on screen.
  const view =
    query.isError || !query.isFetchedAfterMount ? undefined : query.data;
  useEffect(() => fail(""), [id, view?.version]);

  const last = view?.events.at(-1);
  const pending =
    failed &&
    view &&
    failed.permit.taskId === id &&
    last &&
    (failed.permit.purpose === "DECLARE"
      ? ["ROOT", "REQUEST"].includes(last.eventType)
      : !view.revoked &&
        !view.expired &&
        last.eventType ===
          (failed.permit.purpose === "RUN" ? "AUTHORIZE" : "RECONFIRM"))
      ? failed
      : undefined;
  const deadline =
    pending && last ? (last.mandate?.expiresAt ?? last.at + 60000) : 0;
  useEffect(() => {
    if (!deadline) return;
    const timer = setTimeout(
      () => tick(Date.now()),
      Math.max(0, deadline - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [deadline]);
  const expired = deadline <= Math.max(now, Date.now());

  async function submit(
    operation: () => Promise<Permit | void>,
    done?: (permit: Permit) => void,
  ) {
    working(true);
    fail("");
    try {
      const permit = await operation();
      if (permit?.mandate) {
        try {
          await deliver(permit);
        } catch (e) {
          const status = e instanceof HandoffError ? e.status : 0;
          setFailed({
            permit,
            message:
              e instanceof HandoffError
                ? e.message
                : "凭证转交失败，请核对任务记录。",
            retryable: !status || status === 429 || status >= 500,
          });
          done?.(permit);
          return false;
        }
        done?.(permit);
      }
      setFailed(undefined);
      return true;
    } catch (e) {
      fail((e as Error).message);
      return false;
    } finally {
      await client.invalidateQueries({ queryKey: ["tasks"] });
      if (id) await query.refetch();
      working(false);
    }
  }

  const retry =
    pending?.retryable && !expired
      ? () => {
          if (Date.now() >= deadline) {
            tick(Date.now());
            return;
          }
          void submit(async () => pending.permit);
        }
      : undefined;
  const message =
    pending?.retryable && expired
      ? pending.permit.purpose === "DECLARE"
        ? "声明凭证已过期，请续发。"
        : pending.permit.purpose === "RECONFIRM"
          ? "付款凭证已过期，请重新核对申请后确认。"
          : "运行凭证已过期。请先核对回执和授权状态，再决定是否撤销授权并重新提交。"
      : pending?.message;
  return {
    view,
    busy,
    error: query.error?.message || error || message || "",
    retry,
    submit,
    refresh: () => void query.refetch(),
    ask: (originalRequest: string, done: (permit: Permit) => void) =>
      submit(() => api<Permit>("tasks", { originalRequest }), done),
    confirm: (fixture: string) => {
      const latest = view?.declarations.at(-1);
      return submit(() =>
        api<Permit>("tasks/" + id + "/confirm", {
          version: latest?.declaration.version,
          declarationDigest: latest?.digest,
          fixture,
        }),
      );
    },
    again: (p: { id: string; requestHash: string }) =>
      submit(() =>
        api<Permit>("events/" + p.id + "/confirm", {
          requestHash: p.requestHash,
        }),
      ),
    renew: () =>
      submit(() => api<Permit>("tasks/" + id + "/declaration-mandate", {})),
    revoke: () =>
      submit(() =>
        api<void>("tasks/" + id + "/revoke", { version: view?.version }),
      ),
  };
}
export type Task = ReturnType<typeof useTask>;
