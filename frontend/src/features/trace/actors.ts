import {
  Bot,
  CalendarDays,
  CalendarClock,
  CalendarCheck2,
  UserRound,
  ClipboardList,
  Search,
  Scale,
  ShoppingBag,
  CreditCard,
  ShieldCheck,
} from "lucide-react";
const icons: Record<string, typeof Bot> = {
  User: UserRound,
  PlannerAgent: ClipboardList,
  ComparisonAgent: Scale,
  OrderAgent: ShoppingBag,
  PaymentAgent: CreditCard,
  SchedulerAgent: CalendarClock,
  BookingAgent: CalendarCheck2,
  Gateway: ShieldCheck,
};
export const actorIcon = (actor: string) =>
  actor.startsWith("SearchAgent")
    ? Search
    : actor.startsWith("CalendarAgent-")
      ? CalendarDays
      : (icons[actor] ?? Bot);
