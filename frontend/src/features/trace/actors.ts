import {
  Bot,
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
  Gateway: ShieldCheck,
};
export const actorIcon = (actor: string) =>
  actor.startsWith("SearchAgent") ? Search : (icons[actor] ?? Bot);
