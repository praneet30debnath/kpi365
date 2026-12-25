import type { ReviewState } from './types';
import type { Direction, FieldType, Unit } from './templates';

export type CycleStatus = 'DRAFT' | 'OPEN' | 'CLOSED';
export type Role = 'EMPLOYEE' | 'RATER' | 'APPROVER' | 'SKIP_LEVEL' | 'ANCESTOR' | 'ADMIN';

export interface CycleView {
  id: string;
  name: string;
  startDate: string;
  endDate: string;
  targetLockDate: string;
  ratingDeadline: string;
  status: CycleStatus;
  approvalLevels: number | null;
  challengeWindowDays: number | null;
  openedAt: string | null;
  closedAt: string | null;
  rowVersion: number;
}

export interface CycleOverview {
  counts: Partial<Record<ReviewState, number>>;
  needsRater: number;
  needsTemplate: number;
  overdue: number;
}

export interface PersonRef {
  id: string;
  name: string | null;
}

export interface ReviewSummary {
  id: string;
  cycleId: string;
  cycleName: string;
  employee: PersonRef;
  rater?: PersonRef;
  templateId?: string;
  state: ReviewState;
  round: number;
  rowVersion: number;
  targetsAcknowledgedAt?: string;
  finalScore?: number;
}

/** Values the viewer may not see are absent. Targets are always present when set. */
export interface ItemView {
  fieldId: string;
  name: string;
  description?: string;
  type: FieldType;
  unit?: Unit;
  unitLabel?: string;
  weight: number;
  direction?: Direction;
  target?: number;
  actual?: number;
  rating?: number;
  yes?: boolean;
  score?: number;
  comment?: string;
}

export interface ApprovalView {
  seq: number;
  approver: PersonRef;
  decision: 'PENDING' | 'APPROVED' | 'SENT_BACK' | 'SKIPPED';
  comment?: string;
  decidedAt?: string;
}

export interface DisputeView {
  reason: string;
  createdAt: string;
  skipLevel?: PersonRef;
  skipLevelComment?: string;
  outcome?: 'UPHELD' | 'REVISED';
  resolutionComment?: string;
  decidedBy?: PersonRef;
  decidedAt?: string;
}

export interface ReviewView {
  id: string;
  cycleId: string;
  cycleName: string;
  cycleStatus: CycleStatus;
  employee: PersonRef;
  rater?: PersonRef;
  templateId?: string;
  state: ReviewState;
  round: number;
  rowVersion: number;
  targetsAcknowledgedAt?: string;
  ratedAt?: string;
  challengeDeadline?: string;
  challengeUsed: boolean;
  finalScore?: number;
  items: ItemView[];
  approvals?: ApprovalView[];
  dispute?: DisputeView;
  viewerRoles: Role[];
}

export interface DisputeRow {
  reviewId: string;
  cycleId: string;
  employee: PersonRef;
  rater?: PersonRef;
  reason: string;
  createdAt: string;
  skipLevel?: PersonRef;
  skipLevelComment?: string;
  blocked: boolean;
  rowVersion: number;
}

export const CYCLES_KEY = ['cycles'];
export const REVIEWS_KEY = ['reviews'];

/** Today's date as YYYY-MM-DD in UTC, matching how the server compares cycle dates. */
export function todayUtc() {
  return new Date().toISOString().slice(0, 10);
}

export function formatDate(d: string) {
  return new Date(`${d}T00:00:00`).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
}
