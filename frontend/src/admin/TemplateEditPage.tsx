import { useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Badge, Button, Group, Paper, Stack, Table, Text, TextInput } from '@mantine/core';
import { IconCopy, IconPlus, IconSparkles } from '@tabler/icons-react';
import { useNavigate, useParams } from 'react-router-dom';
import { ApiError } from '../api/client';
import { api, useAction, useApi } from '../api/hooks';
import { appliesTo, DEFAULT_BANDS, TYPE_LABEL, UNIT_LABEL, type FieldView, type TemplateView } from '../api/templates';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';
import { ConfirmButton } from '../components/ConfirmButton';
import { FieldEditor, newField, type FieldDraft } from './FieldEditor';
import { ScorePreview } from './ScorePreview';
import { TEMPLATES_KEY } from './TemplatesPage';
import classes from './TemplateEditPage.module.css';

function toDraft(f: FieldView): FieldDraft {
  return { key: f.id, name: f.name, description: f.description ?? '', type: f.type, unit: f.unit ?? 'INR',
    unitLabel: f.unitLabel ?? '', weight: f.weight, direction: f.direction ?? 'HIGHER_BETTER', bands: f.bands ?? { ...DEFAULT_BANDS } };
}

/** What PUT /fields expects: unit, direction and bands only on numeric KPIs. */
function toBody(f: FieldDraft) {
  const base = { name: f.name.trim(), description: f.description.trim() || null, type: f.type, weight: f.weight === '' ? null : f.weight };
  return f.type === 'NUMERIC'
    ? { ...base, unit: f.unit, unitLabel: f.unit === 'CUSTOM' ? f.unitLabel.trim() || null : null, direction: f.direction, bands: f.bands }
    : base;
}

export function TemplateEditPage() {
  const { id } = useParams();
  const key = [...TEMPLATES_KEY, id];
  const q = useApi<TemplateView>(key, `/api/templates/${id}`);
  const t = q.data;
  if (q.error) return <Page title="KPI template"><ErrorAlert error={q.error} /></Page>;
  if (!t) return null;
  return t.status === 'DRAFT' ? <DraftEditor key={t.id} t={t} /> : <ReadOnly t={t} />;
}

function DraftEditor({ t }: { t: TemplateView }) {
  const navigate = useNavigate();
  const key = [...TEMPLATES_KEY, t.id];
  const [fields, setFields] = useState<FieldDraft[]>(() => (t.fields ?? []).map(toDraft));
  const [details, setDetails] = useState({ name: t.name, roleTitle: t.roleTitle ?? '', department: t.department ?? '' });
  const [previewing, setPreviewing] = useState(false);
  const qc = useQueryClient();

  const saved = useMemo(() => JSON.stringify((t.fields ?? []).map((f) => toBody(toDraft(f)))), [t]);
  const dirty = JSON.stringify(fields.map(toBody)) !== saved;
  const total = fields.reduce((s, f) => s + (f.weight === '' ? 0 : f.weight), 0);
  const detailsDirty = details.name !== t.name || details.roleTitle !== (t.roleTitle ?? '') || details.department !== (t.department ?? '');

  const saveFields = useAction(() => api<TemplateView>(`/api/templates/${t.id}/fields`, { method: 'PUT',
    body: { rowVersion: t.rowVersion, fields: fields.map(toBody) } }), { invalidate: [TEMPLATES_KEY], success: 'KPIs saved' });
  const saveDetails = useAction(() => api<TemplateView>(`/api/templates/${t.id}`, { method: 'PATCH',
    body: { rowVersion: t.rowVersion, name: details.name.trim(), roleTitle: details.roleTitle.trim() || null,
      department: details.department.trim() || null } }), { invalidate: [TEMPLATES_KEY], success: 'Saved' });
  const publish = useAction(() => api<TemplateView>(`/api/templates/${t.id}/publish`, { method: 'POST', body: { rowVersion: t.rowVersion } }),
    { invalidate: [key, TEMPLATES_KEY], success: 'Published' });
  const remove = useAction(() => api(`/api/templates/${t.id}`, { method: 'DELETE' }), { invalidate: [TEMPLATES_KEY], success: 'Draft deleted' });

  const rowErrors: Record<number, Record<string, string>> = {};
  if (saveFields.error instanceof ApiError) {
    for (const d of (saveFields.error.details ?? []) as { index?: number; field?: string; message?: string }[]) {
      if (typeof d.index === 'number' && d.field) (rowErrors[d.index] ??= {})[d.field] = d.message ?? 'Invalid';
    }
  }
  const generalError = saveFields.error && Object.keys(rowErrors).length === 0 ? saveFields.error : null;

  const move = (i: number, dir: -1 | 1) => setFields((fs) => {
    const next = [...fs];
    [next[i], next[i + dir]] = [next[i + dir], next[i]];
    return next;
  });

  return (
    <Page title={t.name}
          intro={<>Draft · Version {t.versionNo} · for {appliesTo(t)}</>}
          actions={(
            <>
              <ConfirmButton variant="subtle" color="red" question={`Delete the draft "${t.name}"?`} confirmLabel="Delete draft"
                             explanation="The draft and its KPIs are removed. Published versions are not affected."
                             onConfirm={() => remove.mutate(undefined, { onSuccess: () => navigate('/admin/templates') })}>
                Delete draft
              </ConfirmButton>
              <Button variant="default" leftSection={<IconSparkles size={16} />} disabled={dirty || t.weightTotal !== 100}
                      onClick={() => setPreviewing(true)}>Try a score</Button>
            </>
          )}>
      <ErrorAlert error={saveDetails.error ?? publish.error ?? remove.error} />
      <Paper className="k-panel" p="lg">
        <Group align="flex-end" wrap="wrap">
          <TextInput label="Name" value={details.name} style={{ flex: '2 1 220px' }} onChange={(e) => setDetails({ ...details, name: e.currentTarget.value })} />
          <TextInput label="Role title" value={details.roleTitle} style={{ flex: '1 1 160px' }} onChange={(e) => setDetails({ ...details, roleTitle: e.currentTarget.value })} />
          <TextInput label="Department" value={details.department} style={{ flex: '1 1 160px' }} onChange={(e) => setDetails({ ...details, department: e.currentTarget.value })} />
          <Button variant="default" disabled={!detailsDirty || !details.name.trim()} loading={saveDetails.isPending}
                  onClick={() => saveDetails.mutate(undefined, { onSuccess: (v) => qc.setQueryData(key, v) })}>Save details</Button>
        </Group>
      </Paper>

      <Stack gap="sm">
        {fields.length === 0 && (
          <Text c="dimmed">Add the KPIs people in this role are measured on. Their weights must add up to 100%.</Text>
        )}
        {fields.map((f, i) => (
          <FieldEditor key={f.key} field={f} index={i} count={fields.length} errors={rowErrors[i] ?? {}}
                       onChange={(nf) => setFields((fs) => fs.map((x) => (x.key === f.key ? nf : x)))}
                       onMove={(d) => move(i, d)} onRemove={() => setFields((fs) => fs.filter((x) => x.key !== f.key))} />
        ))}
        <Button variant="light" leftSection={<IconPlus size={16} />} w="fit-content" disabled={fields.length >= 30}
                onClick={() => setFields((fs) => [...fs, newField(Math.max(1, Math.min(100, 100 - total)) || 10)])}>
          Add KPI
        </Button>
        <ErrorAlert error={generalError} />
      </Stack>

      <div className={classes.bar}>
        <Group justify="space-between" wrap="wrap" gap="sm">
          <Group gap="sm">
            <Badge size="xl" radius="xl" variant="light" color={total === 100 ? 'teal' : 'marigold'} className="k-num" tt="none">
              {total} / 100
            </Badge>
            <Text size="sm" c="dimmed">
              {total === 100 ? (dirty ? 'Weights add up. Save to publish.' : 'Weights add up.') : `Weights need to add up to 100%.`}
            </Text>
          </Group>
          <Group gap="sm">
            <Button variant="default" disabled={!dirty} loading={saveFields.isPending} onClick={() => saveFields.mutate(undefined, { onSuccess: (v) => { qc.setQueryData(key, v); setFields((v.fields ?? []).map(toDraft)); } })}>
              Save KPIs
            </Button>
            <ConfirmButton color="ultramarine" disabled={dirty || t.weightTotal !== 100 || publish.isPending}
                           question={`Publish "${t.name}"?`} confirmLabel="Publish"
                           explanation={<>From the next cycle that opens, people in {appliesTo(t)} get these KPIs. A published template can't be edited; you can create a new version instead.</>}
                           onConfirm={() => publish.mutate(undefined)}>
              Publish
            </ConfirmButton>
          </Group>
        </Group>
      </div>
      {previewing && <ScorePreview template={t} opened onClose={() => setPreviewing(false)} />}
    </Page>
  );
}

function ReadOnly({ t }: { t: TemplateView }) {
  const navigate = useNavigate();
  const key = [...TEMPLATES_KEY, t.id];
  const [previewing, setPreviewing] = useState(false);
  const newVersion = useAction(() => api<TemplateView>(`/api/templates/${t.id}/new-version`, { method: 'POST' }),
    { invalidate: [TEMPLATES_KEY] });
  const archive = useAction(() => api(`/api/templates/${t.id}/archive`, { method: 'POST' }), { invalidate: [key, TEMPLATES_KEY], success: 'Archived' });
  return (
    <Page title={t.name}
          intro={<><StateBadge state={t.status} /> Version {t.versionNo} · for {appliesTo(t)}</>}
          actions={t.status === 'PUBLISHED' && (
            <>
              <Button variant="default" leftSection={<IconSparkles size={16} />} onClick={() => setPreviewing(true)}>Try a score</Button>
              <ConfirmButton variant="subtle" color="red" question={`Archive "${t.name}"?`} confirmLabel="Archive"
                             explanation="People in this role stop getting this template in new cycles. Reviews already using it keep it."
                             onConfirm={() => archive.mutate(undefined)}>Archive</ConfirmButton>
              <Button leftSection={<IconCopy size={16} />} loading={newVersion.isPending}
                      onClick={() => newVersion.mutate(undefined, { onSuccess: (n) => navigate(`/admin/templates/${n.id}`) })}>
                Edit as new version
              </Button>
            </>
          )}>
      <ErrorAlert error={newVersion.error ?? archive.error} />
      <TablePanel>
        <Table verticalSpacing="sm" horizontalSpacing="lg" miw={560}>
          <Table.Thead>
            <Table.Tr><Table.Th>KPI</Table.Th><Table.Th>Marked as</Table.Th><Table.Th>Bands (5 / 4 / 3 / 2)</Table.Th><Table.Th ta="right">Weight</Table.Th></Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {(t.fields ?? []).map((f) => (
              <Table.Tr key={f.id}>
                <Table.Td>
                  <Text fw={600} size="sm">{f.name}</Text>
                  {f.description && <Text size="xs" c="dimmed">{f.description}</Text>}
                </Table.Td>
                <Table.Td>
                  {TYPE_LABEL[f.type]}
                  {f.type === 'NUMERIC' && (
                    <Text size="xs" c="dimmed">
                      {f.unit === 'CUSTOM' ? f.unitLabel : f.unit && UNIT_LABEL[f.unit]} · {f.direction === 'LOWER_BETTER' ? 'lower is better' : 'higher is better'}
                    </Text>
                  )}
                </Table.Td>
                <Table.Td className="k-num">{f.bands ? `${f.bands.min5} / ${f.bands.min4} / ${f.bands.min3} / ${f.bands.min2}%` : '—'}</Table.Td>
                <Table.Td ta="right" className="k-num">{f.weight}%</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </TablePanel>
      {previewing && <ScorePreview template={t} opened onClose={() => setPreviewing(false)} />}
    </Page>
  );
}
