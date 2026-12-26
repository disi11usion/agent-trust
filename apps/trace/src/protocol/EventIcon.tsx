import {
  ListTree,
  PackageCheck,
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
import { AgentIcon } from "../features/agents/AgentIcon";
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
      {event.eventType === "EXEC_RESULT" && event.action === "EXEC_ORDER" ? (
        <PackageCheck aria-hidden="true" />
      ) : ["RETURN", "EXEC_REQ", "EXEC_RESULT"].includes(event.eventType) ? (
        <AgentIcon id={event.agentId} fallback={Icon} />
      ) : (
        <Icon aria-hidden="true" />
      )}
    </span>
  );
}
