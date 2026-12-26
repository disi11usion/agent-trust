import { createContext, useContext } from "react";

/** Whether to print protocol names beside their Chinese labels. */
export const Raw = createContext(false);

export function Term({ text, raw }: { text: string; raw: string }) {
  const shown = useContext(Raw);
  return (
    <>
      {text}
      {shown && text !== raw && <code className="raw">{raw}</code>}
    </>
  );
}
export function Tag({ tone, label }: { tone: string; label: string }) {
  return <span className={"tag " + tone}>{label}</span>;
}
export function State({
  code,
  state,
}: {
  code: string;
  state: { tone: string; label: string };
}) {
  const shown = useContext(Raw);
  return (
    <Tag
      tone={state.tone}
      label={shown && code ? state.label + " · " + code : state.label}
    />
  );
}
