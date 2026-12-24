import type { Data, Evidence, View } from "./model";
export type Judgement = {
  tone: "good" | "wait";
  title: string;
  detail: string;
};
type Demo = {
  examples: { fixture: string; label: string; group: string; text: string }[];
  judge: (v: View) => Judgement | undefined;
  tell: (e: Evidence, view: View) => string | undefined;
  names: {
    agents: Record<string, { name: string; duty: string; group: string }>;
    actions: Data;
    fields: Data;
    format: (field: string, value: string) => string;
    headline: (action: string, content: Data) => string | undefined;
  };
};
/** Optional. Everything still works on raw names after demo.ts is deleted. */
export const demo = Object.values(
  import.meta.glob<Demo>("./demo.ts", { eager: true }),
)[0] as Demo | undefined;
