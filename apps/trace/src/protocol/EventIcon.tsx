import {
  ListTree,
  FileCheck2,
  ClipboardList,
  ShieldCheck,
  ReceiptText,
  Store,
  Scale,
  Workflow,
  RotateCcw,
  Fingerprint,
  AlertTriangle,
  FileText,
} from "lucide-react";
import type { Evidence } from "../../../shared/src/model";

export function EventIcon({ event, kind }: { event: Evidence; kind?: string }) {
  const Icon =
    (
      {
        AUTHORIZE: ShieldCheck,
        RECONFIRM: Fingerprint,
        EXEC_RESULT: ReceiptText,
        EXEC_REQ: ClipboardList,
        VERDICT: FileCheck2,
        FAILURE: AlertTriangle,
        RETRY: RotateCcw,
        DECLARE: FileText,
        ACCEPT: Workflow,
      } as Record<string, typeof Store>
    )[event.eventType] ??
    (kind === "decide" ? Scale : kind === "query" ? Store : ListTree);
  return (
    <span className="symbol">
      <Icon />
    </span>
  );
}
