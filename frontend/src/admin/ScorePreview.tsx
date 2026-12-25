import { useState } from 'react';
import { Button, Drawer, Group, NumberInput, SegmentedControl, Stack, Switch, Text } from '@mantine/core';
import { api, useAction } from '../api/hooks';
import type { FieldView, PreviewResult, TemplateView } from '../api/templates';
import { ScoreMeter } from '../components/ScoreMeter';
import { ErrorAlert } from '../components/ErrorAlert';

type Input = { rating?: number; yes?: boolean; actual?: number; target?: number };

/** Try marks against the saved KPIs and see the score the server would give. Nothing is stored. */
export function ScorePreview({ template, opened, onClose }: { template: TemplateView; opened: boolean; onClose: () => void }) {
  const fields = template.fields ?? [];
  const [inputs, setInputs] = useState<Record<string, Input>>({});
  const preview = useAction((body: { inputs: Record<string, Input> }) =>
    api<PreviewResult>(`/api/templates/${template.id}/preview-score`, { method: 'POST', body }));
  const set = (f: FieldView, patch: Input) => setInputs((all) => ({ ...all, [f.id]: { ...all[f.id], ...patch } }));
  const result = preview.data;

  return (
    <Drawer opened={opened} onClose={onClose} position="right" size="md" title="Try a score">
      <Stack>
        <Text size="sm" c="dimmed">Enter example marks to check the weights and bands behave the way you expect.</Text>
        {fields.map((f) => {
          const r = result?.fields.find((x) => x.fieldId === f.id);
          return (
            <Stack key={f.id} gap={6} pb="sm" style={{ borderBottom: '1px solid var(--k-line)' }}>
              <Group justify="space-between">
                <Text fw={600} size="sm">{f.name} <Text span c="dimmed" fw={400}>· {f.weight}%</Text></Text>
                {r && <ScoreMeter score={r.score} />}
              </Group>
              {f.type === 'RATING_1_5' && (
                <SegmentedControl aria-label={`Rating for ${f.name}`} data={['1', '2', '3', '4', '5']}
                                  value={inputs[f.id]?.rating ? String(inputs[f.id].rating) : ''}
                                  onChange={(v) => set(f, { rating: Number(v) })} />
              )}
              {f.type === 'YES_NO' && (
                <Switch label="Yes" checked={inputs[f.id]?.yes ?? false} onChange={(e) => set(f, { yes: e.currentTarget.checked })} />
              )}
              {f.type === 'NUMERIC' && (
                <Group grow>
                  <NumberInput label={`Actual for ${f.name}`} labelProps={{ style: { fontSize: 12 } }} min={0} thousandSeparator=","
                               value={inputs[f.id]?.actual ?? ''} onChange={(v) => set(f, { actual: v === '' ? undefined : Number(v) })} />
                  <NumberInput label={`Target for ${f.name}`} labelProps={{ style: { fontSize: 12 } }} min={0} thousandSeparator=","
                               value={inputs[f.id]?.target ?? ''} onChange={(v) => set(f, { target: v === '' ? undefined : Number(v) })} />
                </Group>
              )}
              {r?.achievementPercent != null && <Text size="xs" c="dimmed">{Number(r.achievementPercent)}% of target</Text>}
            </Stack>
          );
        })}
        <ErrorAlert error={preview.error} />
        <Button loading={preview.isPending} onClick={() => preview.mutate({ inputs: withDefaults(fields, inputs) })}>
          Work out the score
        </Button>
        {result && (
          <Group justify="space-between" p="md" className="k-panel">
            <Text fw={600}>Final score</Text>
            <ScoreMeter score={Number(result.finalScore)} size="lg" />
          </Group>
        )}
      </Stack>
    </Drawer>
  );
}

/** A yes/no left untouched means "no". */
function withDefaults(fields: FieldView[], inputs: Record<string, Input>) {
  const out: Record<string, Input> = {};
  for (const f of fields) {
    const i = inputs[f.id] ?? {};
    out[f.id] = f.type === 'YES_NO' ? { yes: i.yes ?? false } : f.type === 'RATING_1_5' ? { rating: i.rating } : { actual: i.actual, target: i.target };
  }
  return out;
}
