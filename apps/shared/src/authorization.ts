import type { EventReport, Evidence, View } from "./model";

export type UserAction = {
  evidence: "CLIENT_SIGNED" | "PLATFORM_RECORDED" | "SUPERSEDED";
  clientId: string | null;
  issuedAt: number | null;
  messageDigest: string | null;
};
export function evidenceText(action?: UserAction) {
  return action?.evidence === "CLIENT_SIGNED"
    ? "业务端签名确认"
    : action?.evidence === "SUPERSEDED"
      ? "新授权替代，平台自动撤销"
      : "仅平台记录";
}
export type GrantHistory = {
  userAction?: UserAction;
  revocationAction?: UserAction | null;
  authorizationEventId: string;
  authorizationId: string;
  authorizationVersion: number;
  declarationVersion: number;
  declarationEventId: string;
  declarationDigest: string;
  userRequestEventId: string;
  authorizedAt: number;
  expiresAt: number;
  expired: boolean;
  catalogDigest: string;
  revocationEventId: string | null;
  revokedAt: number | null;
  successorEventId: string | null;
  mandateEventIds: string[];
  proposalEventIds: string[];
  receiptEventIds: string[];
  conflictEventIds: string[];
  eventIds: string[];
  plan: string[];
  called: string[];
  missingAgents: string[];
  extraAgents: string[];
  gaps: string[];
  unused: string[];
};
export type AuthorityContext = {
  focusEventId: string;
  userAction?: UserAction;
} & Partial<
  Pick<
    GrantHistory,
    | "authorizationEventId"
    | "authorizationId"
    | "authorizationVersion"
    | "declarationEventId"
    | "declarationVersion"
    | "userRequestEventId"
  > & {
    callEventId: string | null;
    mandateEventId: string | null;
    mandateId: string | null;
    directConfirmationEventId: string | null;
    executionRequestEventId: string | null;
    verdictEventId: string | null;
    receiptEventId: string | null;
  }
>;
export type Application = {
  proposalCallEventId: string;
  executionCallEventIds: string[];
  verdictEventIds: string[];
  confirmationEventIds: string[];
  conflictEventIds: string[];
  receiptEventId: string | null;
  basisEventId: string | null;
};

export function title(g: GrantHistory) {
  return "授权 v" + g.authorizationVersion + " · 声明 v" + g.declarationVersion;
}
export function status(g: GrantHistory) {
  return (
    [
      g.revocationEventId && "已撤销",
      g.expired && "已过期",
      g.successorEventId && "已有后续授权",
    ]
      .filter(Boolean)
      .join(" · ") || "有效"
  );
}
export function declarationLabel(v: View, d: View["declarations"][number]) {
  const g = v.authorizationHistory.find(
    (x) => x.authorizationEventId === d.authorizationEventId,
  );
  const state = g
    ? "已形成授权 v" + g.authorizationVersion
    : d.expands
      ? "尚未形成授权"
      : "未扩大范围，仅记录";
  return (
    "声明 v" +
    d.declaration.version +
    " · " +
    state +
    (d.supersededByEventId ? " · 已有新版声明" : "")
  );
}
export const byVersion = (view: View, e: Evidence) =>
  view.authorizationHistory.find(
    (g) => g.authorizationVersion === e.effectiveAuthorizationVersion,
  );

// Event reports retain the entire timeline. A raw version on a new declaration can be stale.
export function focusGrant(v: EventReport) {
  const { authorizationEventId, authorizationVersion } = v.authorizationContext;
  if (authorizationEventId)
    return v.authorizationHistory.find(
      (g) => g.authorizationEventId === authorizationEventId,
    );
  if (authorizationVersion)
    return v.authorizationHistory.find(
      (g) => g.authorizationVersion === authorizationVersion,
    );
  const focus = v.events.find((e) => e.id === v.currentEventId);
  if (focus && !["ROOT", "REQUEST", "DECLARE"].includes(focus.eventType))
    return byVersion(v, focus);
}

// Historical browsing never projects current proposals or their action flags onto an old grant.
export function versionView(v: View, g: GrantHistory): View {
  const members = new Set([...g.eventIds, g.userRequestEventId]);
  const events = v.events.filter((e) => members.has(e.id));
  const grant = events.find((e) => e.id === g.authorizationEventId)!;
  return {
    ...v,
    events,
    version: g.authorizationVersion,
    authorization: grant.authorization,
    originalRequest: events.find((e) => e.id === g.userRequestEventId)!
      .originalRequest!,
    declarations: v.declarations.filter(
      (d) => d.eventId === g.declarationEventId,
    ),
    proposals: g.authorizationVersion === v.version ? v.proposals : [],
    revoked: !!g.revocationEventId,
    expired: g.expired,
    missingAgents: g.missingAgents,
    extraAgents: g.extraAgents,
    gaps: g.gaps,
    unused: g.unused,
  };
}
