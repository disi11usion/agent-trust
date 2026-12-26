import { History as HistoryIcon, X } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { useLocation } from "react-router";
import { History } from "./History";
import type { View } from "../../../shared/src/model";

export function HistoryDrawer({ view }: { view?: View }) {
  const [slot, setSlot] = useState<HTMLElement | null>(null);
  const ref = useRef<HTMLDialogElement>(null);
  const location = useLocation();
  useEffect(() => setSlot(document.getElementById("history-slot")), []);
  useEffect(() => {
    ref.current?.close();
  }, [location.key]);
  return (
    <>
      {slot &&
        createPortal(
          <button
            className="history-button"
            onClick={() => ref.current?.showModal()}
          >
            <HistoryIcon />
            任务历史
          </button>,
          slot,
        )}
      <dialog
        className="history-drawer"
        aria-label="任务历史"
        ref={ref}
        onClick={(e) => {
          if (e.target === e.currentTarget) ref.current?.close();
        }}
      >
        <div>
          <div className="panel-head">
            <h2>任务历史</h2>
            <button
              aria-label="关闭任务历史"
              onClick={() => ref.current?.close()}
            >
              <X />
            </button>
          </div>
          <History id={view?.taskId} view={view} />
        </div>
      </dialog>
    </>
  );
}
