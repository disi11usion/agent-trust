import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { type Agent, type Permit, type View } from "../../shared/src/model";
import { api, deliver } from "./api";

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

  async function submit(
    operation: () => Promise<Permit | void>,
    done?: (permit: Permit) => void,
  ) {
    working(true);
    fail("");
    try {
      const permit = await operation();
      if (permit?.mandate) {
        await deliver(permit);
        done?.(permit);
      }
      await client.invalidateQueries({ queryKey: ["tasks"] });
      if (id) await query.refetch();
      return true;
    } catch (e) {
      await client.invalidateQueries({ queryKey: ["tasks"] });
      if (id) await query.refetch();
      fail((e as Error).message);
      return false;
    } finally {
      working(false);
    }
  }
  return {
    view,
    busy,
    error: error || query.error?.message || "",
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
