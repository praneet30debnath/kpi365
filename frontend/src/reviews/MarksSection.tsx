import { Group, NumberInput, Paper, Stack, Text, Textarea } from '@mantine/core';
import type { ItemView } from '../api/reviews';
import { formatUnit } from '../api/templates';
import { RatingPicker } from '../components/RatingPicker';
import { ScoreMeter } from '../components/ScoreMeter';
import classes from './MarksSection.module.css';

export interface MarkDraft {
  rating?: number | null;
  yes?: boolean | null;
  actual?: number | null;
  comment?: string;
}

const YES = 5;
const NO = 1;

function unitPrefix(i: ItemView) {
  return i.unit === 'INR' ? '₹' : undefined;
}

function unitSuffix(i: ItemView) {
  if (i.unit === 'PERCENT') return '%';
  if (i.unit === 'HOURS') return ' h';
  if (i.unit === 'CUSTOM' && i.unitLabel) return ` ${i.unitLabel}`;
  return undefined;
}

/**
 * Every KPI of the review: what it is, its target, the mark and its score. Inputs appear only for the parts
 * the viewer may change; everything else is read-only.
 */
export function MarksSection({ items, marksHidden, editMarks, editTargets, marks, targets, onMark, onTarget, errors }: {
  items: ItemView[];
  marksHidden: boolean;
  editMarks: boolean;
  editTargets: boolean;
  marks: Record<string, MarkDraft>;
  targets: Record<string, number | null>;
  onMark: (fieldId: string, m: MarkDraft) => void;
  onTarget: (fieldId: string, v: number | null) => void;
  errors: Record<string, string>;
}) {
  if (items.length === 0) {
    return <Paper className="k-panel" p="lg"><Text c="dimmed">This review has no KPIs yet. An Admin needs to give it a KPI template.</Text></Paper>;
  }
  return (
    <Stack gap="sm">
      {items.map((i) => {
        const m = marks[i.fieldId] ?? {};
        const err = errors[i.fieldId];
        return (
          <Paper key={i.fieldId} className={`k-panel ${classes.kpi}`} p="lg" data-kpi={i.fieldId} data-error={err ? true : undefined}>
            <Group justify="space-between" align="flex-start" wrap="nowrap" gap="md">
              <Stack gap={2} style={{ minWidth: 0 }}>
                <Text fw={650} ff="heading">{i.name}</Text>
                <Text size="xs" c="dimmed">
                  {i.weight}% of the score
                  {i.type === 'NUMERIC' && ` · ${i.direction === 'LOWER_BETTER' ? 'lower is better' : 'higher is better'}`}
                </Text>
                {i.description && <Text size="sm" c="dimmed" mt={4} maw={560}>{i.description}</Text>}
              </Stack>
              <ScoreMeter score={i.score} hiddenReason={marksHidden ? 'hidden' : 'unscored'} />
            </Group>

            <Group mt="md" gap="xl" align="flex-end" wrap="wrap">
              {i.type === 'NUMERIC' && (
                editTargets ? (
                  <NumberInput label={`Target for ${i.name}`} value={targets[i.fieldId] ?? ''} min={0} w={200} className="k-num"
                               prefix={unitPrefix(i)} suffix={unitSuffix(i)} thousandSeparator="," thousandsGroupStyle={i.unit === 'INR' ? 'lakh' : 'thousand'}
                               decimalScale={4} onChange={(v) => onTarget(i.fieldId, v === '' ? null : Number(v))} />
                ) : (
                  <Stack gap={0}>
                    <Text size="xs" c="dimmed">Target</Text>
                    <Text fw={600} className="k-num">{i.target != null ? formatUnit({ unit: i.unit ?? null, unitLabel: i.unitLabel ?? null }, i.target) : 'Not set yet'}</Text>
                  </Stack>
                )
              )}
              {editMarks ? (
                <>
                  {i.type === 'RATING_1_5' && (
                    <RatingPicker label={`Rating for ${i.name}`} value={m.rating} onChange={(v) => onMark(i.fieldId, { ...m, rating: v })} />
                  )}
                  {i.type === 'YES_NO' && (
                    <RatingPicker label={`${i.name}: yes or no`} options={[YES, NO]} names={{ [YES]: 'Yes', [NO]: 'No' }}
                                  value={m.yes == null ? null : m.yes ? YES : NO} onChange={(v) => onMark(i.fieldId, { ...m, yes: v === YES })} />
                  )}
                  {i.type === 'NUMERIC' && (
                    <NumberInput label={`Actual for ${i.name}`} value={m.actual ?? ''} min={0} w={200} className="k-num"
                                 prefix={unitPrefix(i)} suffix={unitSuffix(i)} thousandSeparator="," thousandsGroupStyle={i.unit === 'INR' ? 'lakh' : 'thousand'}
                                 decimalScale={4} onChange={(v) => onMark(i.fieldId, { ...m, actual: v === '' ? null : Number(v) })} />
                  )}
                </>
              ) : !marksHidden && (
                <ReadOnlyMark item={i} />
              )}
            </Group>

            {editMarks ? (
              <Textarea mt="md" label={`Comment on ${i.name}`} labelProps={{ className: classes.quietLabel }} autosize minRows={1} maxRows={5}
                        placeholder="What went well, what to improve" value={m.comment ?? ''}
                        onChange={(e) => onMark(i.fieldId, { ...m, comment: e.currentTarget.value })} />
            ) : i.comment && (
              <Text mt="md" size="sm" className={classes.comment}>{i.comment}</Text>
            )}
            {err && <Text size="sm" c="red" mt="sm" role="alert">{err}</Text>}
          </Paper>
        );
      })}
    </Stack>
  );
}

function ReadOnlyMark({ item: i }: { item: ItemView }) {
  if (i.type === 'RATING_1_5' && i.rating != null) return <Mark label="Rating" value={`${i.rating} of 5`} />;
  if (i.type === 'YES_NO' && i.yes != null) return <Mark label="Answer" value={i.yes ? 'Yes' : 'No'} />;
  if (i.type === 'NUMERIC' && i.actual != null) {
    return <Mark label="Actual" value={formatUnit({ unit: i.unit ?? null, unitLabel: i.unitLabel ?? null }, i.actual)} />;
  }
  return null;
}

function Mark({ label, value }: { label: string; value: string }) {
  return (
    <Stack gap={0}>
      <Text size="xs" c="dimmed">{label}</Text>
      <Text fw={600} className="k-num">{value}</Text>
    </Stack>
  );
}
