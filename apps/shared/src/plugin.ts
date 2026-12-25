import type { Data, Evidence, View } from "./model";
export type Judgement = {
  tone: "good" | "wait";
  title: string;
  detail: string;
};
type Demo = {
  tell: (e: Evidence, view: View) => string | undefined;
  names: {
    agents: Record<string, { name: string; duty: string; group: string }>;
    actions: Data;
    fields: Data;
    format: (field: string, value: string) => string;
    headline: (action: string, content: Data) => string | undefined;
  };
};
import * as names from "./names";
import { tell } from "./telling";
export const demo: Demo = { names, tell };
