import { Expand, Shrink, LocateFixed, GitBranch, Layers } from "lucide-react";
import { PathTools } from "./PathTools";
import { useSearchParams } from "react-router";
import type { EventReport, Evidence } from "../../../shared/src/model";
export function GraphTools({
  v,
  focus,
  side,
  extra,
  showSide,
  showExtra,
  wide,
  toggle,
  pick,
  showDetails,
}: {
  v: EventReport;
  focus: Evidence;
  side: boolean;
  extra: boolean;
  showSide: (on: boolean) => void;
  showExtra: (on: boolean) => void;
  wide: boolean;
  toggle: () => void;
  pick: (id: string) => void;
  showDetails: () => void;
}) {
  const t = v.backwardTrace;
  const [params, setParams] = useSearchParams();
  const field = params.get("path") ?? "";
  const detailed = params.get("detail") === "1";
  return (
    <div className="graphbar">
      <PathTools
        focus={focus}
        mode={detailed}
        field={field}
        change={(key, value) => {
          const next = new URLSearchParams(params);
          if (value) next.set(key, value);
          else next.delete(key);
          if (key === "path" && value) {
            next.delete("inspect");
            showDetails();
          }
          setParams(next, { replace: true, preventScrollReset: true });
        }}
      />
      <button
        aria-label={"旁支证据 " + t.sideBranchEventIds.length}
        aria-pressed={side}
        onClick={() => showSide(!side)}
      >
        <GitBranch />
        旁支
        <span className="switch" />
      </button>
      <button
        aria-label={"辅助证据 " + t.supportingEventIds.length}
        title="辅助证据"
        aria-pressed={extra}
        onClick={() => showExtra(!extra)}
      >
        <Layers />
        {extra && <span>辅助 {t.supportingEventIds.length}</span>}
      </button>
      <button
        aria-label={"定位起点 #" + focus.eventNo}
        title="定位起点"
        onClick={() => {
          pick(focus.id);
          const node = document.querySelector<HTMLElement>(".backward .origin");
          node?.focus({ preventScroll: true });
          node?.scrollIntoView({ block: "center" });
        }}
      >
        <LocateFixed />
      </button>
      <button
        aria-label={wide ? "退出专注" : "专注模式"}
        title={wide ? "退出专注" : "专注模式"}
        onClick={toggle}
      >
        {wide ? <Shrink /> : <Expand />}
      </button>
    </div>
  );
}
