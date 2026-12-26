import {
  Box,
  CalendarCheck,
  CalendarClock,
  CalendarDays,
  CalendarSearch,
  ClipboardList,
  CreditCard,
  ListTree,
  ReceiptText,
  Scale,
  Store,
  Workflow,
  type LucideIcon,
} from "lucide-react";

// Presentation only. Never use the current directory to interpret a historical event.
const icons = new Map<string, LucideIcon>([
  ["Orchestrator", Workflow],
  ["PlannerAgent", ListTree],
  ["SearchAgent-A", Store],
  ["SearchAgent-B", Store],
  ["SearchAgent-C", Store],
  ["ComparisonAgent", Scale],
  ["OrderAgent", ClipboardList],
  ["PaymentAgent", CreditCard],
  ["Merchant", ReceiptText],
  ["CalendarAgent", CalendarSearch],
  ["SchedulerAgent", CalendarClock],
  ["BookingAgent", CalendarCheck],
  ["Calendar", CalendarDays],
]);

export function AgentIcon({
  id,
  fallback = Box,
}: {
  id: string;
  fallback?: LucideIcon;
}) {
  const Icon = icons.get(id) ?? fallback;
  return <Icon aria-hidden="true" />;
}
