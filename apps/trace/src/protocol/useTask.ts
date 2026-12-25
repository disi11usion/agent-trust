import { useQuery } from "@tanstack/react-query";
import type { Agent, View } from "../../../shared/src/model";
import { api } from "./api";
export const useAgents = () =>
  useQuery({
    queryKey: ["agents"],
    queryFn: () => api<Agent[]>("agents"),
    refetchInterval: 60000,
  });

export function useTask(id?: string) {
  const query = useQuery({
    queryKey: ["view", id],
    enabled: !!id,
    queryFn: () => api<View>("tasks/" + id + "/view"),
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
  return {
    view,
    error: query.error?.message,
    refresh: () => void query.refetch(),
  };
}
export type Task = ReturnType<typeof useTask>;
