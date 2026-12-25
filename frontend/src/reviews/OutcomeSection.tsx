import { useState } from 'react';
import { Button, Group, Modal, NumberInput, Radio, Stack, Text, Textarea } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { api, useAction } from '../api/hooks';
import { REVIEWS_KEY, type ItemView, type ReviewView, type Role } from '../api/reviews';
import { ConfirmButton } from '../components/ConfirmButton';
import { ErrorAlert } from '../components/ErrorAlert';
import { RatingPicker } from '../components/RatingPicker';

const done = (message: string) => () => notifications.show({ color: 'teal', message });

/** After approval: the employee responds, a dispute is decided, an Admin can reopen. */
export function OutcomeSection({ review: r, reviewKey }: { review: ReviewView; reviewKey: unknown[] }) {
  const roles = new Set<Role>(r.viewerRoles);
  return (
    <>
      {r.state === 'RATED' && roles.has('EMPLOYEE') && <Respond review={r} reviewKey={reviewKey} />}
      {r.state === 'RATED' && !roles.has('EMPLOYEE') && r.challengeDeadline && (
        <Text size="sm" c="dimmed">Waiting for {r.employee.name} to accept or challenge, until {new Date(r.challengeDeadline).toLocaleDateString()}. After that it becomes final.</Text>
      )}
      {r.dispute && <DisputeCard review={r} reviewKey={reviewKey} roles={roles} />}
      {r.state === 'FINAL' && roles.has('ADMIN') && r.cycleStatus === 'OPEN' && <Reopen review={r} reviewKey={reviewKey} />}
    </>
  );
}

function Respond({ review: r, reviewKey }: { review: ReviewView; reviewKey: unknown[] }) {
  const [challenging, setChallenging] = useState(false);
  const [reason, setReason] = useState('');
  const act = useAction((a: 'accept' | 'challenge') => api<ReviewView>(`/api/reviews/${r.id}/${a}`, { method: 'POST',
    body: a === 'accept' ? { rowVersion: r.rowVersion } : { rowVersion: r.rowVersion, reason: reason.trim() } }),
  { invalidate: [reviewKey, REVIEWS_KEY] });
  const deadline = r.challengeDeadline ? new Date(r.challengeDeadline) : null;
  return (
    <Stack gap="xs">
      <Text size="sm">
        Your rating is ready.{deadline && <> Respond by {deadline.toLocaleDateString()}; after that it becomes final as it is.</>}
      </Text>
      <ErrorAlert error={act.error} />
      {challenging ? (
        <Stack gap="xs">
          <Textarea label="Why you disagree" description="HR decides, with input from your manager's manager. You can challenge once."
                    autosize minRows={3} value={reason} autoFocus onChange={(e) => setReason(e.currentTarget.value)} />
          <Group grow>
            <Button variant="default" onClick={() => setChallenging(false)}>Cancel</Button>
            <Button color="marigold" disabled={!reason.trim()} loading={act.isPending}
                    onClick={() => act.mutate('challenge', { onSuccess: () => { setChallenging(false); done('Challenge sent to HR')(); } })}>
              Send challenge
            </Button>
          </Group>
        </Stack>
      ) : (
        <Group grow>
          <Button variant="default" disabled={r.challengeUsed || act.isPending} onClick={() => setChallenging(true)}>Raise a challenge</Button>
          <ConfirmButton color="teal" question="Accept this rating?" confirmLabel="Accept rating" disabled={act.isPending}
                         explanation="Your rating becomes final and can't be challenged afterwards."
                         onConfirm={() => act.mutate('accept', { onSuccess: done('Rating accepted') })}>
            Accept rating
          </ConfirmButton>
        </Group>
      )}
    </Stack>
  );
}

function DisputeCard({ review: r, reviewKey, roles }: { review: ReviewView; reviewKey: unknown[]; roles: Set<Role> }) {
  const d = r.dispute!;
  const open = r.state === 'DISPUTED';
  const [input, setInput] = useState(d.skipLevelComment ?? '');
  const sendInput = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/dispute/input`, { method: 'POST', body: { comment: input.trim() } }),
    { invalidate: [reviewKey], success: 'Your input was added' });
  return (
    <Stack gap="xs">
      <Text size="sm" fw={600}>{open ? 'Challenged' : 'Challenge'}</Text>
      <Text size="sm" style={{ whiteSpace: 'pre-wrap' }}>“{d.reason}”</Text>
      {d.skipLevelComment && !roles.has('SKIP_LEVEL') && (
        <Text size="sm" c="dimmed">{d.skipLevel?.name ?? 'Skip-level manager'}: <Text span c="var(--k-ink)">{d.skipLevelComment}</Text></Text>
      )}
      {open && roles.has('SKIP_LEVEL') && (
        <Stack gap="xs">
          <ErrorAlert error={sendInput.error} />
          <Textarea label="Your input for HR" description="Optional. HR sees it when deciding." autosize minRows={2}
                    value={input} onChange={(e) => setInput(e.currentTarget.value)} />
          <Button variant="default" disabled={!input.trim()} loading={sendInput.isPending} onClick={() => sendInput.mutate(undefined)}>Send input</Button>
        </Stack>
      )}
      {open && roles.has('ADMIN') && <Decide review={r} reviewKey={reviewKey} />}
      {d.outcome && (
        <Text size="sm" c="dimmed">
          {d.outcome === 'UPHELD' ? 'Rating upheld' : 'Rating revised'} by {d.decidedBy?.name}{d.resolutionComment ? `: ${d.resolutionComment}` : ''}
        </Text>
      )}
    </Stack>
  );
}

type Revision = { rating?: number; yes?: boolean; actual?: number | null };

function Decide({ review: r, reviewKey }: { review: ReviewView; reviewKey: unknown[] }) {
  const [outcome, setOutcome] = useState<'UPHELD' | 'REVISED'>('UPHELD');
  const [note, setNote] = useState('');
  const [rev, setRev] = useState<Record<string, Revision>>(() => Object.fromEntries(r.items.map((i) => [i.fieldId, { rating: i.rating, yes: i.yes, actual: i.actual }])));
  const decide = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/dispute/decide`, { method: 'POST', body: {
    rowVersion: r.rowVersion, outcome, comment: note.trim(),
    ...(outcome === 'REVISED' ? { items: r.items.map((i) => revisionBody(i, rev[i.fieldId] ?? {})) } : {}),
  } }), { invalidate: [reviewKey, REVIEWS_KEY, ['disputes']], success: 'Decision saved. The rating is final.' });
  return (
    <Stack gap="sm" pt="xs" style={{ borderTop: '1px solid var(--k-line)' }}>
      <Text size="sm" fw={600}>Your decision</Text>
      <ErrorAlert error={decide.error} />
      <Radio.Group value={outcome} onChange={(v) => setOutcome(v as typeof outcome)}>
        <Stack gap={6}>
          <Radio value="UPHELD" label="Keep the rating" />
          <Radio value="REVISED" label="Revise the rating" />
        </Stack>
      </Radio.Group>
      {outcome === 'REVISED' && (
        <Stack gap="xs">
          {r.items.map((i) => (
            <Stack key={i.fieldId} gap={4}>
              <Text size="xs" c="dimmed">{i.name}</Text>
              {i.type === 'RATING_1_5' && <RatingPicker label={`Revised rating for ${i.name}`} value={rev[i.fieldId]?.rating}
                                                        onChange={(v) => setRev({ ...rev, [i.fieldId]: { rating: v } })} />}
              {i.type === 'YES_NO' && <RatingPicker label={`Revised answer for ${i.name}`} options={[5, 1]} names={{ 5: 'Yes', 1: 'No' }}
                                                    value={rev[i.fieldId]?.yes == null ? null : rev[i.fieldId].yes ? 5 : 1}
                                                    onChange={(v) => setRev({ ...rev, [i.fieldId]: { yes: v === 5 } })} />}
              {i.type === 'NUMERIC' && <NumberInput aria-label={`Revised actual for ${i.name}`} value={rev[i.fieldId]?.actual ?? ''} min={0}
                                                    onChange={(v) => setRev({ ...rev, [i.fieldId]: { actual: v === '' ? null : Number(v) } })} />}
            </Stack>
          ))}
        </Stack>
      )}
      <Textarea label="Decision note" description="The employee and rater see this" autosize minRows={2} value={note}
                onChange={(e) => setNote(e.currentTarget.value)} />
      <Button disabled={!note.trim()} loading={decide.isPending} onClick={() => decide.mutate(undefined)}>Decide</Button>
    </Stack>
  );
}

function revisionBody(i: ItemView, v: Revision) {
  if (i.type === 'RATING_1_5') return { fieldId: i.fieldId, rating: v.rating ?? null };
  if (i.type === 'YES_NO') return { fieldId: i.fieldId, yes: v.yes ?? null };
  return { fieldId: i.fieldId, actual: v.actual ?? null };
}

function Reopen({ review: r, reviewKey }: { review: ReviewView; reviewKey: unknown[] }) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const reopen = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/reopen`, { method: 'POST', body: { rowVersion: r.rowVersion, reason: reason.trim() } }),
    { invalidate: [reviewKey, REVIEWS_KEY], success: 'Reopened. The rater has been told.' });
  return (
    <>
      <Button variant="subtle" color="red" onClick={() => setOpen(true)}>Reopen review</Button>
      <Modal opened={open} onClose={() => setOpen(false)} title="Reopen this review?" centered>
        <Stack>
          <Text size="sm">It goes back to the rater as a draft and runs through approval again. The employee sees "under revision" until it is approved, and can challenge again.</Text>
          <ErrorAlert error={reopen.error} />
          <Textarea label="Reason" required autosize minRows={2} value={reason} onChange={(e) => setReason(e.currentTarget.value)} />
          <Group justify="flex-end">
            <Button variant="default" onClick={() => setOpen(false)}>Cancel</Button>
            <Button color="red" disabled={!reason.trim()} loading={reopen.isPending}
                    onClick={() => reopen.mutate(undefined, { onSuccess: () => { setOpen(false); setReason(''); } })}>Reopen</Button>
          </Group>
        </Stack>
      </Modal>
    </>
  );
}
