import { Route, ChevronDown } from "lucide-react";
import type { Evidence } from "../../../shared/src/model";
import { byImportance, fieldName } from "../../../shared/src/words";

export function PathTools({
  focus,
  mode,
  field,
  change,
}: {
  focus: Evidence;
  mode: boolean;
  field: string;
  change: (key: string, value: string) => void;
}) {
  const keys = byImportance(focus.lineage ?? [], (l) => l.field).map(
    (l) => l.field,
  );
  return (
    <>
      <div role="group" aria-label="图的详细程度" className="modes">
        {["简略", "详细"].map((x, i) => (
          <button
            key={x}
            aria-pressed={!!i === mode}
            onClick={() => change("detail", i ? "1" : "")}
          >
            {x}
          </button>
        ))}
      </div>
      {!!keys.length && (
        <label className="field-picker">
          <Route />
          {field ? fieldName(field) : "字段追溯"}
          <ChevronDown />
          <select
            aria-label="沿字段追溯"
            value={field}
            onChange={(e) => change("path", e.target.value)}
          >
            <option value="">全部字段</option>
            {keys.map((k) => (
              <option key={k} value={k}>
                {fieldName(k)}
              </option>
            ))}
          </select>
        </label>
      )}
    </>
  );
}
