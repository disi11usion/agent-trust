import { renderToStaticMarkup } from "react-dom/server";
import { MemoryRouter } from "react-router";
import { expect, test } from "vitest";
import { indexFields } from "../../../shared/src/fieldGraph";
import type { EventReport } from "../../../shared/src/model";
import { FieldPath } from "./FieldPath";

function render(broken: boolean) {
  const view = {
    taskId: "task",
    currentEventId: "report",
    events: [
      {
        id: "report",
        eventType: "RETURN",
        agentId: "Custom",
        eventNo: 7,
        lineage: [
          {
            field: "tag",
            sensitive: true,
            actual: "private-value",
            origin: "generated",
            provenance: { kind: "AGENT_GENERATED" },
          },
        ],
      },
    ],
    fieldGraph: {
      nodes: [
        {
          id: "out",
          eventId: "report",
          field: "tag",
          position: "OUTPUT",
          agentId: "Custom",
        },
      ],
      edges: [],
      issues: broken ? [{ target: "out", reason: "MISSING_TRANSFER" }] : [],
    },
  } as unknown as EventReport;
  return renderToStaticMarkup(
    <MemoryRouter>
      <FieldPath
        view={view}
        field="tag"
        graph={indexFields(view)?.("report", "tag")}
      />
    </MemoryRouter>,
  );
}

test("a custom field has a masked source summary and a linked graph without invented inputs", () => {
  const html = render(false);
  expect(html).toContain("tag从哪里来");
  expect(html).toContain("自行生成");
  expect(html).toContain("已隐藏");
  expect(html).not.toContain("private-value");
  expect(html).not.toContain("计算公式");
  expect(html).toContain("fieldEvent=report&amp;field=tag");
});
test("a transfer gap remains visible in the field summary", () => {
  expect(render(true)).toContain("转交字段缺失");
});
