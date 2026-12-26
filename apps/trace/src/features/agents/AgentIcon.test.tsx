import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { agents } from "../../../../shared/src/names";
import { AgentIcon } from "./AgentIcon";

const icon = (id: string) => renderToStaticMarkup(<AgentIcon id={id} />);
test("every demo identity has a role icon and unknown identities keep the neutral fallback", () => {
  const fallback = icon("Unknown");
  expect(fallback).toContain("lucide-box");
  for (const id of Object.keys(agents)) expect(icon(id)).not.toBe(fallback);
  expect(icon("SearchAgent-A")).toBe(icon("SearchAgent-B"));
  expect(icon("PlannerAgent")).not.toBe(icon("ComparisonAgent"));
  expect(icon("CalendarAgent")).not.toBe(icon("SchedulerAgent"));
});
