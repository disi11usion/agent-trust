import type { Grant, BackwardTrace } from "./model";

type Outcome = { value: string; reasonCode: string };
type Proof = {
  eventId: string | null;
  signer: string | null;
  coverage: string;
};
type Observation = { received: string; observed: string };
export type Inputs = {
  receipt: Proof;
  context: Proof;
  resultEventId: string | null;
  inputs: (Observation & {
    sourceEventId: string;
    visibility: string;
    provided: boolean;
    declaredUsed: boolean | null;
    selected: boolean | null;
    fields: (Observation & { field: string })[];
  })[];
};
export type Delegation = {
  delegator: string;
  delegatee: string;
  parentEventId: string;
  resources: string[];
  remainingDepth: number;
  canRedelegate: boolean;
  issuedAt: number;
  expiresAt: number;
  grant: Grant;
};
export type Decision = {
  status: string;
  historicalVerdict: Outcome;
  historicalReplay?: { outcome: Outcome };
  currentPolicyOnHistoricalInputs?: { outcome: Outcome };
  context: null | {
    policy: { policyVersion: string; engineVersion: string };
    policyDigest: string;
    checks: {
      checkedRuleIds: string[];
      matchedRuleIds: string[];
      skippedRuleIds: string[];
      evidenceRefs: string[];
      blockingEvidenceRefs: string[];
    };
  };
};
export type Completeness = {
  focusEventId: string;
  authorizationVersion: number | null;
  delegationEventIds: string[];
  path: { status: string; issues: BackwardTrace["gaps"] };
  authorizationScope: {
    status: string;
    issues: {
      eventId: string;
      callee: string;
      reason: string;
      disposition: string;
      onCausalPath: boolean;
    }[];
  };
  executionEligibility: {
    source: string;
    reasonCode: string | null;
    evaluationTime: number | null;
    blockingEvidenceRefs: string[];
    verdictEventId: string | null;
  };
};
