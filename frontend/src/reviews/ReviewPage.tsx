import { useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Group, Paper, Stack, Text, Title } from '@mantine/core';
import { IconHourglassHigh } from '@tabler/icons-react';
import { useParams } from 'react-router-dom';
import { ApiError } from '../api/client';
import { api, useAction, useApi } from '../api/hooks';
import { REVIEWS_KEY, type ItemView, type ReviewView, type Role } from '../api/reviews';
import { Page } from '../layout/Page';
import { LifecycleTrack } from '../components/LifecycleTrack';
import { ScoreMeter } from '../components/ScoreMeter';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import { MarksSection, type MarkDraft } from './MarksSection';
import { AcknowledgeTargets, SaveTargets } from './TargetsSection';
import { ReviewActions } from './ReviewActions';
import classes from './ReviewPage.module.css';

const SHOWN_TO_EMPLOYEE = ['RATED', 'DISPUTED', 'FINAL'];

export function reviewKey(id: string | undefined) {
  return [...REVIEWS_KEY, id];
}

function marksFrom(items: ItemView[]): Record<string, MarkDraft> {
  return Object.fromEntries(items.map((i) => [i.fieldId, { rating: i.rating ?? null, yes: i.yes ?? null, actual: i.actual ?? null, comment: i.comment ?? '' }]));
}

function targetsFrom(items: ItemView[]): Record<string, number | null> {
  return Object.fromEntries(items.filter((i) => i.type === 'NUMERIC').map((i) => [i.fieldId, i.target ?? null]));
}

function markBody(items: ItemView[], marks: Record<string, MarkDraft>) {
  return items.map((i) => {
    const m = marks[i.fieldId] ?? {};
    const comment = m.comment?.trim() ? m.comment.trim() : null;
    if (i.type === 'RATING_1_5') return { fieldId: i.fieldId, rating: m.rating ?? null, comment };
    if (i.type === 'YES_NO') return { fieldId: i.fieldId, yes: m.yes ?? null, comment };
    return { fieldId: i.fieldId, actual: m.actual ?? null, comment };
  });
}

/** One review, for whoever opens it. What they can see and do comes from the API's viewerRoles and state. */
export function ReviewPage() {
  const { id } = useParams();
  const q = useApi<ReviewView>(reviewKey(id), `/api/reviews/${id}`);
  if (q.error) {
    return (
      <Page title="Review">
        <ErrorAlert error={q.error.status === 404 ? new Error("This review doesn't exist, or it isn't one you can see.") : q.error} />
      </Page>
    );
  }
  if (!q.data) return null;
  return <ReviewBody key={`${q.data.id}`} review={q.data} />;
}

function ReviewBody({ review: r }: { review: ReviewView }) {
  const key = reviewKey(r.id);
  const roles = new Set<Role>(r.viewerRoles);
  const isEmployee = roles.has('EMPLOYEE');
  const draft = r.state === 'DRAFT' && r.cycleStatus === 'OPEN';
  const editMarks = draft && roles.has('RATER');
  const editTargets = draft && (roles.has('RATER') || roles.has('ADMIN'));
  const seesMarks = roles.has('RATER') || roles.has('APPROVER') || roles.has('SKIP_LEVEL') || roles.has('ADMIN')
    || SHOWN_TO_EMPLOYEE.includes(r.state);

  const [marks, setMarks] = useState(() => marksFrom(r.items));
  const [targets, setTargets] = useState(() => targetsFrom(r.items));
  const [reason, setReason] = useState('');
  const [needsReason, setNeedsReason] = useState(false);
  // Each save puts the server's answer in the cache and re-seeds only its own part, so unsaved edits elsewhere on
  // the page survive (and a conflict reload keeps the person's edits for their retry).
  const qc = useQueryClient();
  const adopt = (v: ReviewView) => qc.setQueryData(key, v);

  const marksDirty = useMemo(() => JSON.stringify(markBody(r.items, marks)) !== JSON.stringify(markBody(r.items, marksFrom(r.items))), [r, marks]);
  const targetsDirty = JSON.stringify(targets) !== JSON.stringify(targetsFrom(r.items));

  const saveMarks = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/marks`, { method: 'PUT',
    body: { rowVersion: r.rowVersion, items: markBody(r.items, marks) } }), { invalidate: [key], success: 'Marks saved' });
  const submit = useAction(async () => {
    let rowVersion = r.rowVersion;
    if (marksDirty) {
      const saved = await api<ReviewView>(`/api/reviews/${r.id}/marks`, { method: 'PUT', body: { rowVersion, items: markBody(r.items, marks) } });
      adopt(saved); // even if the submit below fails, the page now holds the saved marks and their rowVersion
      setMarks(marksFrom(saved.items));
      rowVersion = saved.rowVersion;
    }
    return api<ReviewView>(`/api/reviews/${r.id}/submit`, { method: 'POST', body: { rowVersion } });
  }, { invalidate: [key, REVIEWS_KEY], success: (v) => (v.state === 'RATED' ? 'Submitted. The employee can see it now.' : 'Submitted for approval') });
  const saveTargets = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/targets`, { method: 'PUT', body: {
    rowVersion: r.rowVersion,
    targets: Object.entries(targets).map(([fieldId, target]) => ({ fieldId, target })), // null clears a target
    ...(needsReason ? { reason: reason.trim() } : {}),
  } }), { invalidate: [key], success: 'Targets saved' });
  const acknowledge = useAction(() => api<ReviewView>(`/api/reviews/${r.id}/acknowledge-targets`, { method: 'POST' }),
    { invalidate: [key], success: 'Thanks. Your manager can see you acknowledged them.' });

  useEffect(() => {
    if (saveTargets.error instanceof ApiError && saveTargets.error.code === 'REASON_REQUIRED') setNeedsReason(true);
  }, [saveTargets.error]);

  // Errors that point at a KPI are shown on that KPI.
  const fieldErrors: Record<string, string> = {};
  for (const err of [saveMarks.error, submit.error, saveTargets.error]) {
    if (!(err instanceof ApiError)) continue;
    for (const d of (err.details ?? []) as { fieldId?: string }[]) {
      if (d?.fieldId) fieldErrors[d.fieldId] = err.code === 'MARKS_INCOMPLETE' ? 'Needs a mark' : err.message;
    }
  }
  // ...and everything else (plus the "every KPI needs a mark" summary) above the actions.
  const pointsAtKpi = (e: unknown) => e instanceof ApiError && (e.details ?? []).some((d) => (d as { fieldId?: string })?.fieldId);
  const pageError = [submit.error, saveMarks.error, saveTargets.error]
    .find((e) => e && !(saveTargets.error === e && needsReason) && (!pointsAtKpi(e) || (e as ApiError).code === 'MARKS_INCOMPLETE'));

  const reopened = r.round > 1;
  return (
    <Page title={r.employee.name ?? 'Review'}
          intro={<>{r.cycleName}{r.rater ? ` · rated by ${r.rater.name}` : ' · no rater yet'}</>}
          actions={<StateBadge state={r.state} />}>
      <Paper className="k-panel" p="lg"><LifecycleTrack state={r.state} round={r.round} /></Paper>

      {isEmployee && !SHOWN_TO_EMPLOYEE.includes(r.state) && r.state !== 'CANCELLED' && (
        <Alert variant="light" color="ultramarine" icon={<IconHourglassHigh size={18} />}>
          {reopened
            ? 'Your review is being revised. You will see the new rating here once it is approved.'
            : 'Your rating is being prepared. You will see it here once it is approved. Your targets are below.'}
        </Alert>
      )}

      <div className={classes.layout}>
        <MarksSection items={r.items} marksHidden={!seesMarks} editMarks={editMarks} editTargets={editTargets}
                      marks={marks} targets={targets} errors={fieldErrors}
                      onMark={(f, m) => setMarks((all) => ({ ...all, [f]: m }))}
                      onTarget={(f, v) => setTargets((all) => ({ ...all, [f]: v }))} />

        <aside className={classes.side}>
          <Paper className="k-panel" p="lg">
            <Stack gap="md">
              <Stack gap={6}>
                <Text size="sm" c="dimmed">Final score</Text>
                {r.finalScore != null
                  ? <ScoreMeter score={Number(r.finalScore)} size="lg" />
                  : <ScoreMeter score={null} hiddenReason={seesMarks ? 'unscored' : 'hidden'} />}
              </Stack>
              <ErrorAlert error={pageError ?? acknowledge.error} />
              {isEmployee && <AcknowledgeTargets review={r} busy={acknowledge.isPending} onAcknowledge={() => acknowledge.mutate(undefined)} />}
              {editTargets && r.items.some((i) => i.type === 'NUMERIC') && (
                <SaveTargets dirty={targetsDirty} needsReason={needsReason} reason={reason} onReason={setReason}
                             busy={saveTargets.isPending} onSave={() => saveTargets.mutate(undefined, { onSuccess: (v) => { adopt(v); setTargets(targetsFrom(v.items)); setNeedsReason(false); setReason(''); } })} />
              )}
              {editMarks && (
                <Group grow>
                  <Button variant="default" disabled={!marksDirty || submit.isPending} loading={saveMarks.isPending}
                          onClick={() => saveMarks.mutate(undefined, { onSuccess: (v) => { adopt(v); setMarks(marksFrom(v.items)); } })}>Save marks</Button>
                  <Button disabled={saveMarks.isPending} loading={submit.isPending} onClick={() => submit.mutate(undefined)}>
                    Submit for approval
                  </Button>
                </Group>
              )}
              <ReviewActions review={r} />
            </Stack>
          </Paper>
          {r.state === 'CANCELLED' && <Text size="sm" c="dimmed">This person was excluded from the cycle.</Text>}
          {!editMarks && roles.has('RATER') && r.state === 'DRAFT' && r.cycleStatus !== 'OPEN' && (
            <Title order={4}>This cycle is closed.</Title>
          )}
        </aside>
      </div>
    </Page>
  );
}
