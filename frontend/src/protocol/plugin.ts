import type { View } from "./model";
type Demo = {
  examples: { fixture: string; label: string; group: string; text: string }[];
  judge: (v: View) => string | undefined;
};
export const demo = Object.values(
  import.meta.glob<Demo>("./demo.ts", { eager: true }),
)[0] as Demo | undefined;
