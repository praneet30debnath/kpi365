import { Badge } from '@mantine/core';

const LOOK: Record<string, { label: string; color: string; variant?: string }> = {
  // reviews
  DRAFT: { label: 'Draft', color: 'gray' },
  IN_APPROVAL: { label: 'In approval', color: 'ultramarine' },
  RATED: { label: 'Rated', color: 'marigold' },
  DISPUTED: { label: 'Disputed', color: 'red' },
  FINAL: { label: 'Final', color: 'teal' },
  CANCELLED: { label: 'Excluded', color: 'gray', variant: 'outline' },
  // cycles and templates
  OPEN: { label: 'Open', color: 'ultramarine' },
  CLOSED: { label: 'Closed', color: 'gray', variant: 'outline' },
  PUBLISHED: { label: 'Published', color: 'teal' },
  ARCHIVED: { label: 'Archived', color: 'gray', variant: 'outline' },
  // people and companies
  ACTIVE: { label: 'Active', color: 'teal' },
  INVITED: { label: 'Invited', color: 'marigold' },
  DEACTIVATED: { label: 'Deactivated', color: 'gray', variant: 'outline' },
  SUSPENDED: { label: 'Suspended', color: 'red', variant: 'outline' },
  // approval steps
  PENDING: { label: 'Waiting', color: 'marigold' },
  APPROVED: { label: 'Approved', color: 'teal' },
  SENT_BACK: { label: 'Sent back', color: 'red' },
  SKIPPED: { label: 'Skipped', color: 'gray', variant: 'outline' },
};

export function StateBadge({ state }: { state: string }) {
  const look = LOOK[state] ?? { label: state, color: 'gray' };
  return (
    // never squeezed into "Act…" by a narrow table column
    <Badge color={look.color} variant={look.variant ?? 'light'} size="sm" tt="none" fw={600}
           style={{ flexShrink: 0, overflow: 'visible' }} styles={{ label: { overflow: 'visible' } }}>
      {look.label}
    </Badge>
  );
}

export function stateLabel(state: string) {
  return LOOK[state]?.label ?? state;
}
