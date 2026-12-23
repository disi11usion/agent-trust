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
  Store,
  Workflow,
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
  Platform: ShieldCheck,
  Merchant: Store,
  Calendar: CalendarDays,
  Orchestrator: Workflow,
};
const names: Record<string, string> = {
  User: "用户",
  PlannerAgent: "任务规划",
  ComparisonAgent: "比价决策",
  OrderAgent: "下单",
  PaymentAgent: "付款",
  SchedulerAgent: "排期决策",
  BookingAgent: "预订",
  Gateway: "网关",
  Platform: "平台结论",
  Merchant: "商户执行",
  Calendar: "日历执行",
  Orchestrator: "编排",
};
export const actorName = (actor: string) =>
  names[actor] ??
  actor.replace("SearchAgent-", "商户 ").replace("CalendarAgent-", "日程 ");
export const actorIcon = (actor: string) =>
  actor.startsWith("SearchAgent")
    ? Search
    : actor.startsWith("CalendarAgent-")
      ? CalendarDays
      : (icons[actor] ?? Bot);
