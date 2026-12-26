import {
  useLayoutEffect,
  useRef,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import {
  ChevronDown,
  ChevronUp,
  PanelRightClose,
  PanelRightOpen,
  ReceiptText,
} from "lucide-react";
import type { Evidence } from "../../../shared/src/model";
import { shortCaption } from "./ExecutionPoints";

const narrow = () => matchMedia("(max-width:949px)");
function subscribe(notify: () => void) {
  const mq = narrow();
  mq.addEventListener("change", notify);
  return () => mq.removeEventListener("change", notify);
}
type Mode = "auto" | "open" | "closed";
export function Inspector({
  event,
  field,
  mode,
  setMode,
  wide,
  children,
}: {
  event: Evidence;
  field: string;
  mode: Mode;
  setMode: (m: Mode) => void;
  wide: boolean;
  children: ReactNode;
}) {
  const mobile = useSyncExternalStore(subscribe, () => narrow().matches);
  const ref = useRef<HTMLDialogElement>(null);
  const content = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const open = !wide && (mode === "open" || (mode === "auto" && !mobile));
  useLayoutEffect(() => {
    const el = ref.current!;
    if (open) {
      if (mobile) el.showModal();
      else el.show();
    }
    return () => el.close();
  }, [open, mobile]);
  useLayoutEffect(() => {
    if (content.current) content.current.scrollTop = 0;
  }, [event.id, field, open]);
  function close() {
    setMode("closed");
    requestAnimationFrame(() => button.current?.focus({ preventScroll: true }));
  }
  return (
    <>
      {!open && !wide && (
        <button
          className="inspect-open"
          ref={button}
          onClick={() => setMode("open")}
          aria-label="证据详情"
        >
          {mobile ? (
            <>
              <ReceiptText />
              <strong>{shortCaption(event)}</strong>证据详情
              <ChevronUp />
            </>
          ) : (
            <>
              <PanelRightOpen />
              证据详情
            </>
          )}
        </button>
      )}
      <dialog
        className="inspector"
        ref={ref}
        aria-label="证据详情"
        onClick={(e) => {
          if (e.target === ref.current) close();
        }}
        onCancel={(e) => {
          e.preventDefault();
          close();
        }}
      >
        <div className="panel-head">
          <h2>证据详情</h2>
          <button aria-label="收起详情" title="收起详情" onClick={close}>
            {mobile ? <ChevronDown /> : <PanelRightClose />}
          </button>
        </div>
        <div className="inspect-body" ref={content}>
          {children}
        </div>
      </dialog>
    </>
  );
}
