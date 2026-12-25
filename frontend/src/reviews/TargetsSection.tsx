import { Button, Stack, Text, TextInput } from '@mantine/core';
import { IconCircleCheck } from '@tabler/icons-react';
import type { ReviewView } from '../api/reviews';

/** The employee's acknowledgement of their targets: recorded, never required. */
export function AcknowledgeTargets({ review, onAcknowledge, busy }: { review: ReviewView; onAcknowledge: () => void; busy: boolean }) {
  const hasTargets = review.items.some((i) => i.target != null);
  if (!hasTargets) return null;
  if (review.targetsAcknowledgedAt) {
    return (
      <Text size="sm" c="dimmed">
        <IconCircleCheck size={16} style={{ verticalAlign: '-3px', marginRight: 4 }} color="var(--mantine-color-teal-6)" />
        You acknowledged these targets on {new Date(review.targetsAcknowledgedAt).toLocaleDateString()}.
      </Text>
    );
  }
  return (
    <Stack gap="xs">
      <Text size="sm">Your targets for this cycle are set. Let your manager know you've seen them.</Text>
      <Button variant="light" onClick={onAcknowledge} loading={busy}>Acknowledge targets</Button>
    </Stack>
  );
}

/** Save button for targets, plus the reason box once the API says targets are locked. */
export function SaveTargets({ dirty, needsReason, reason, onReason, onSave, busy }: {
  dirty: boolean; needsReason: boolean; reason: string; onReason: (r: string) => void; onSave: () => void; busy: boolean;
}) {
  return (
    <Stack gap="xs">
      {needsReason && (
        <TextInput label="Reason for changing locked targets" required value={reason} autoFocus
                   description="Kept in the audit log" onChange={(e) => onReason(e.currentTarget.value)} />
      )}
      <Button variant="default" disabled={!dirty || (needsReason && !reason.trim())} loading={busy} onClick={onSave}>Save targets</Button>
    </Stack>
  );
}
