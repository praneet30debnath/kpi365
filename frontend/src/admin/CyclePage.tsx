import { useMemo, useState } from 'react';
import { ActionIcon, Alert, Button, Chip, Group, Menu, Modal, Paper, Select, Stack, Table, Text, Textarea, TextInput, UnstyledButton } from '@mantine/core';
import { IconChartBar, IconDots, IconFileUpload, IconUserPlus } from '@tabler/icons-react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../api/client';
import { api, useAction, useApi } from '../api/hooks';
import { CYCLES_KEY, formatDate, todayUtc, type CycleOverview, type CycleView, type ReviewSummary } from '../api/reviews';
import type { ReviewState } from '../api/types';
import type { TemplateView } from '../api/templates';
import { USERS_KEY, type Employee } from '../api/users';
import { Page } from '../layout/Page';
import { StateBadge, stateLabel } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';
import { ConfirmButton } from '../components/ConfirmButton';
import { CsvUpload } from '../components/CsvUpload';
import { ScoreMeter } from '../components/ScoreMeter';
import classes from './CyclePage.module.css';

type Filter = { kind: 'all' } | { kind: 'state'; state: ReviewState } | { kind: 'needsRater' } | { kind: 'needsTemplate' };

const PIPELINE: ReviewState[] = ['DRAFT', 'IN_APPROVAL', 'RATED', 'DISPUTED', 'FINAL'];

function query(f: Filter) {
  if (f.kind === 'state') return `?state=${f.state}`;
  if (f.kind === 'needsRater') return '?needsRater=true';
  if (f.kind === 'needsTemplate') return '?needsTemplate=true';
  return '';
}

export function CyclePage() {
  const { id } = useParams();
  const key = [...CYCLES_KEY, id];
  const cycle = useApi<CycleView>(key, `/api/cycles/${id}`);
  const c = cycle.data;
  const live = c && c.status !== 'DRAFT';
  const overview = useApi<CycleOverview>([...key, 'overview'], live ? `/api/cycles/${id}/overview` : null);
  const [filter, setFilter] = useState<Filter>({ kind: 'all' });
  const reviews = useApi<ReviewSummary[]>([...key, 'reviews', query(filter)], live ? `/api/cycles/${id}/reviews${query(filter)}` : null);
  const [uploading, setUploading] = useState(false);
  const [joining, setJoining] = useState(false);
  const [fix, setFix] = useState<{ kind: 'rater' | 'template' | 'exclude'; review: ReviewSummary } | null>(null);

  const transition = useAction((action: 'open' | 'close') => api<CycleView>(`/api/cycles/${id}/${action}`, {
    method: 'POST', body: { rowVersion: c?.rowVersion } }), { invalidate: [key, CYCLES_KEY] });

  if (cycle.error) return <Page title="Review cycle"><ErrorAlert error={cycle.error} /></Page>;
  if (!c) return null;
  const open = c.status === 'OPEN';
  const locked = todayUtc() > c.targetLockDate;
  const notFinal = transition.error instanceof ApiError && transition.error.code === 'REVIEWS_NOT_FINAL'
    ? (transition.error.details ?? []).length : null;

  return (
    <Page title={c.name}
          intro={<>{formatDate(c.startDate)} – {formatDate(c.endDate)}. Targets lock on {formatDate(c.targetLockDate)}; ratings are due {formatDate(c.ratingDeadline)}.</>}
          actions={(
            <>
              <StateBadge state={c.status} />
              {live && <Button variant="default" component={Link} to={`/admin/cycles/${c.id}/report`} leftSection={<IconChartBar size={16} />}>Report</Button>}
              {c.status === 'DRAFT' && (
                <ConfirmButton color="ultramarine" question={`Open ${c.name}?`} confirmLabel="Open cycle" loading={transition.isPending}
                               explanation="Everyone who is invited or active gets a review with the KPI template that matches them, and their manager as rater. Approval levels and the challenge window are fixed for this cycle from your current settings."
                               onConfirm={() => transition.mutate('open')}>Open cycle</ConfirmButton>
              )}
              {open && (
                <ConfirmButton variant="default" color="ultramarine" question={`Close ${c.name}?`} confirmLabel="Close cycle" loading={transition.isPending}
                               explanation="A closed cycle is read-only: no more changes and no reopening reviews."
                               onConfirm={() => transition.mutate('close')}>Close cycle</ConfirmButton>
              )}
            </>
          )}>
      {notFinal !== null
        ? <Alert color="marigold" variant="light">{notFinal} {notFinal === 1 ? 'review is' : 'reviews are'} not final yet. Close the cycle once every review is final or excluded.</Alert>
        : <ErrorAlert error={transition.error} />}

      {c.status === 'DRAFT' && (
        <Paper className="k-panel" p="lg">
          <Text>Before you open this cycle, check that everyone has a <Link to="/admin/templates">KPI template</Link> and a manager. People without a manager need a rater assigned after opening.</Text>
        </Paper>
      )}

      {live && overview.data && (
        <Stack gap="sm">
          <div className={classes.pipeline}>
            {PIPELINE.map((s) => {
              const active = filter.kind === 'state' && filter.state === s;
              return (
                <UnstyledButton key={s} className={classes.stage} data-active={active || undefined} aria-pressed={active}
                                onClick={() => setFilter(active ? { kind: 'all' } : { kind: 'state', state: s })}>
                  <Text ff="heading" fw={700} size="xl" className="k-num">{overview.data.counts[s] ?? 0}</Text>
                  <Text size="xs" c="dimmed">{stateLabel(s)}</Text>
                </UnstyledButton>
              );
            })}
          </div>
          <Group gap="xs">
            {overview.data.needsRater > 0 && (
              <Chip checked={filter.kind === 'needsRater'} color="marigold" variant="light"
                    onChange={(on) => setFilter(on ? { kind: 'needsRater' } : { kind: 'all' })}>
                {overview.data.needsRater} need a rater
              </Chip>
            )}
            {overview.data.needsTemplate > 0 && (
              <Chip checked={filter.kind === 'needsTemplate'} color="marigold" variant="light"
                    onChange={(on) => setFilter(on ? { kind: 'needsTemplate' } : { kind: 'all' })}>
                {overview.data.needsTemplate} need a template
              </Chip>
            )}
            {overview.data.overdue > 0 && <Text size="sm" c="red">{overview.data.overdue} past the rating deadline</Text>}
          </Group>
        </Stack>
      )}

      {live && (
        <Stack gap="sm">
          <Group justify="space-between">
            <Text fw={600}>{filter.kind === 'all' ? 'Everyone in this cycle' : 'Filtered'}{filter.kind !== 'all' && (
              <Button variant="subtle" size="compact-sm" ml="xs" onClick={() => setFilter({ kind: 'all' })}>Show everyone</Button>
            )}</Text>
            {open && (
              <Group gap="xs">
                <Button variant="default" size="sm" leftSection={<IconUserPlus size={16} />} onClick={() => setJoining(true)}>Add someone who joined</Button>
                <Button variant="default" size="sm" leftSection={<IconFileUpload size={16} />} onClick={() => setUploading(true)}>Upload targets</Button>
              </Group>
            )}
          </Group>
          <ErrorAlert error={reviews.error} />
          <TablePanel>
            <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover miw={680}>
              <Table.Thead>
                <Table.Tr><Table.Th>Employee</Table.Th><Table.Th>Rater</Table.Th><Table.Th>Status</Table.Th><Table.Th>Score</Table.Th><Table.Th /></Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {(reviews.data ?? []).map((r) => (
                  <Table.Tr key={r.id}>
                    <Table.Td><Text component={Link} to={`/reviews/${r.id}`} fw={600} size="sm" c="var(--k-ink)">{r.employee.name}</Text></Table.Td>
                    <Table.Td>
                      {r.rater ? r.rater.name : open && r.state === 'DRAFT' ? (
                        <Button size="compact-sm" variant="light" color="marigold" aria-label={`Assign rater for ${r.employee.name}`}
                                onClick={() => setFix({ kind: 'rater', review: r })}>Assign rater</Button>
                      ) : <Text span c="dimmed">—</Text>}
                    </Table.Td>
                    <Table.Td>
                      <StateBadge state={r.state} />
                      {!r.templateId && r.state !== 'CANCELLED' && <Text size="xs" c="var(--k-marigold)">No KPI template</Text>}
                    </Table.Td>
                    <Table.Td><ScoreMeter score={r.finalScore} hiddenReason="unscored" /></Table.Td>
                    <Table.Td ta="right">
                      {open && r.state !== 'FINAL' && r.state !== 'CANCELLED' && (
                        <Menu position="bottom-end" withinPortal>
                          <Menu.Target>
                            <ActionIcon variant="subtle" color="gray" aria-label={`More actions for ${r.employee.name}`}><IconDots size={18} /></ActionIcon>
                          </Menu.Target>
                          <Menu.Dropdown>
                            {r.state === 'DRAFT' && <Menu.Item onClick={() => setFix({ kind: 'rater', review: r })}>Change rater</Menu.Item>}
                            {r.state === 'DRAFT' && <Menu.Item onClick={() => setFix({ kind: 'template', review: r })}>Change KPI template</Menu.Item>}
                            <Menu.Item color="red" onClick={() => setFix({ kind: 'exclude', review: r })}>Exclude from cycle</Menu.Item>
                          </Menu.Dropdown>
                        </Menu>
                      )}
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
            {reviews.isSuccess && reviews.data.length === 0 && <Text c="dimmed" p="lg">Nobody here.</Text>}
          </TablePanel>
        </Stack>
      )}

      <FixModal fix={fix && { ...fix, review: reviews.data?.find((x) => x.id === fix.review.id) ?? fix.review }}
                cycleKey={key} onClose={() => setFix(null)} />
      {joining && <JoinerModal cycleId={c.id} cycleKey={key} onClose={() => setJoining(false)} />}
      <TargetUpload cycleId={c.id} locked={locked} opened={uploading} onClose={() => setUploading(false)} cycleKey={key} />
    </Page>
  );
}

function TargetUpload({ cycleId, locked, opened, onClose, cycleKey }: {
  cycleId: string; locked: boolean; opened: boolean; onClose: () => void; cycleKey: unknown[];
}) {
  const [reason, setReason] = useState('');
  const endpoint = `/api/cycles/${cycleId}/targets/import${locked && reason.trim() ? `?reason=${encodeURIComponent(reason.trim())}` : ''}`;
  return (
    <CsvUpload<{ updated: number }> title="Upload targets" endpoint={endpoint} opened={opened} onClose={() => { setReason(''); onClose(); }}
                                    invalidate={[cycleKey]} canUpload={!locked || reason.trim().length > 0}
                                    describe={(r) => `${r.updated} ${r.updated === 1 ? 'target' : 'targets'} updated`}
                                    help={<>Columns: <b>employee_email</b>, <b>field</b> (the KPI name) and <b>target</b>. Only numeric KPIs have targets. If any row has a problem, nothing is saved.</>}
                                    extra={locked && (
                                      <TextInput label="Reason for changing locked targets" required value={reason}
                                                 description="Targets are locked for this cycle; the reason is kept in the audit log."
                                                 onChange={(e) => setReason(e.currentTarget.value)} />
                                    )} />
  );
}

function FixModal({ fix, cycleKey, onClose }: { fix: { kind: 'rater' | 'template' | 'exclude'; review: ReviewSummary } | null; cycleKey: unknown[]; onClose: () => void }) {
  const users = useApi<Employee[]>(USERS_KEY, fix?.kind === 'rater' ? '/api/users' : null);
  const templates = useApi<TemplateView[]>(['templates', 'published'], fix?.kind === 'template' ? '/api/templates?status=PUBLISHED' : null);
  const [value, setValue] = useState<string | null>(null);
  const [reason, setReason] = useState('');
  const act = useAction(() => {
    const r = fix!.review;
    if (fix!.kind === 'rater') return api(`/api/reviews/${r.id}/rater`, { method: 'PUT', body: { rowVersion: r.rowVersion, raterId: value } });
    if (fix!.kind === 'template') return api(`/api/reviews/${r.id}/template`, { method: 'PUT', body: { rowVersion: r.rowVersion, templateId: value } });
    return api(`/api/reviews/${r.id}/exclude`, { method: 'POST', body: { rowVersion: r.rowVersion, reason: reason.trim() } });
  }, { invalidate: [cycleKey], success: fix?.kind === 'rater' ? 'Rater assigned' : fix?.kind === 'template' ? 'KPI template changed' : 'Excluded from the cycle' });

  const close = () => { setValue(null); setReason(''); act.reset(); onClose(); };
  if (!fix) return null;
  const name = fix.review.employee.name;
  const options = fix.kind === 'rater'
    ? (users.data ?? []).filter((u) => u.status !== 'DEACTIVATED' && u.id !== fix.review.employee.id).map((u) => ({ value: u.id, label: u.name }))
    : (templates.data ?? []).map((t) => ({ value: t.id, label: `${t.name} (v${t.versionNo})` }));
  const title = fix.kind === 'rater' ? `Rater for ${name}` : fix.kind === 'template' ? `KPI template for ${name}` : `Exclude ${name}?`;
  return (
    <Modal opened onClose={close} title={title} centered>
      <Stack>
        <ErrorAlert error={act.error} />
        {fix.kind === 'exclude' ? (
          <>
            <Text size="sm">Their review stops here and is kept for the record. Use this for long leave or someone who shouldn't be reviewed this cycle.</Text>
            <Textarea label="Reason" required autosize minRows={2} value={reason} onChange={(e) => setReason(e.currentTarget.value)} />
          </>
        ) : (
          <Select label={fix.kind === 'rater' ? 'Rater' : 'KPI template'} data={options} value={value} onChange={setValue} searchable
                  description={fix.kind === 'template' ? 'Targets already set on this review are cleared.' : undefined} comboboxProps={{ withinPortal: true }} />
        )}
        <Group justify="flex-end">
          <Button variant="default" onClick={close}>Cancel</Button>
          <Button color={fix.kind === 'exclude' ? 'red' : undefined} loading={act.isPending}
                  disabled={fix.kind === 'exclude' ? !reason.trim() : !value}
                  onClick={() => act.mutate(undefined, { onSuccess: close })}>
            {fix.kind === 'rater' ? 'Assign rater' : fix.kind === 'template' ? 'Change template' : 'Exclude'}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}

function JoinerModal({ cycleId, cycleKey, onClose }: { cycleId: string; cycleKey: unknown[]; onClose: () => void }) {
  const users = useApi<Employee[]>(USERS_KEY, '/api/users');
  const all = useApi<ReviewSummary[]>([...cycleKey, 'reviews', 'everyone'], `/api/cycles/${cycleId}/reviews`);
  const [who, setWho] = useState<string | null>(null);
  const add = useAction(() => api(`/api/cycles/${cycleId}/reviews`, { method: 'POST', body: { employeeId: who } }),
    { invalidate: [cycleKey], success: 'Added to the cycle' });
  const options = useMemo(() => {
    const inCycle = new Set((all.data ?? []).map((r) => r.employee.id));
    return (users.data ?? []).filter((u) => u.status !== 'DEACTIVATED' && !inCycle.has(u.id)).map((u) => ({ value: u.id, label: u.name }));
  }, [users.data, all.data]);
  return (
    <Modal opened onClose={onClose} title="Add someone who joined" centered>
      <Stack>
        <Text size="sm">They get a review built the same way as everyone else's: their manager rates them with the template that matches their role.</Text>
        <ErrorAlert error={add.error} />
        <Select label="Employee" data={options} value={who} onChange={setWho} searchable nothingFoundMessage="Everyone is already in this cycle" />
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>Cancel</Button>
          <Button disabled={!who} loading={add.isPending} onClick={() => add.mutate(undefined, { onSuccess: onClose })}>Add to cycle</Button>
        </Group>
      </Stack>
    </Modal>
  );
}
