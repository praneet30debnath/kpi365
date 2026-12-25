import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Badge, Button, Group, Stack, Text, Textarea } from '@mantine/core';
import { api, useAction } from '../api/hooks';
import { REVIEWS_KEY, type ReviewView } from '../api/reviews';
import { useAuth } from '../auth/AuthContext';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import classes from './ApprovalsSection.module.css';

/** The approval chain of this round, and Approve / Send back for whoever is up next. */
export function ApprovalsSection({ review: r, reviewKey }: { review: ReviewView; reviewKey: unknown[] }) {
  const { user } = useAuth();
  const [comment, setComment] = useState('');
  const steps = r.approvals ?? [];
  const current = r.state === 'IN_APPROVAL' ? steps.find((s) => s.decision === 'PENDING') : undefined;
  const mine = current && current.approver.id === user?.id;
  const myLater = !mine && steps.find((s) => s.approver.id === user?.id && s.decision === 'PENDING');

  const decide = useAction((action: 'approve' | 'send-back') => api<ReviewView>(`/api/reviews/${r.id}/${action}`, {
    method: 'POST', body: { rowVersion: r.rowVersion, ...(comment.trim() ? { comment: comment.trim() } : {}) },
  }), { invalidate: [reviewKey, REVIEWS_KEY, ['approvals']] });

  if (steps.length === 0) return null;
  const busy = decide.isPending;
  return (
    <Stack gap="sm">
      <Text size="sm" fw={600}>Approvals</Text>
      <ol className={classes.chain}>
        {steps.map((s) => (
          <li key={s.seq} data-current={s === current || undefined}>
            <Group justify="space-between" wrap="nowrap" gap="xs">
              <Text size="sm" truncate>{s.approver.name}</Text>
              {s === current && mine ? <Badge color="marigold" variant="filled" size="sm" tt="none">Waiting for you</Badge> : <StateBadge state={s.decision} />}
            </Group>
            {s.comment && <Text size="xs" c="dimmed" mt={2}>“{s.comment}”</Text>}
          </li>
        ))}
      </ol>
      {myLater && current && <Text size="sm" c="dimmed">You approve after {current.approver.name}.</Text>}
      {mine && (
        <Stack gap="xs">
          <ErrorAlert error={decide.error} />
          <Textarea label="Comment for the rater" description="Required to send back" autosize minRows={2} value={comment}
                    onChange={(e) => setComment(e.currentTarget.value)} />
          <Group grow>
            <Button variant="default" color="red" disabled={!comment.trim() || busy}
                    onClick={() => decide.mutate('send-back', { onSuccess: () => notify('Sent back to the rater') })}>
              Send back
            </Button>
            <Button disabled={busy} loading={busy && decide.variables === 'approve'}
                    onClick={() => !busy && decide.mutate('approve', { onSuccess: () => notify('Approved') })}>
              Approve
            </Button>
          </Group>
        </Stack>
      )}
    </Stack>
  );
}



function notify(message: string) {
  notifications.show({ color: 'teal', message });
}
