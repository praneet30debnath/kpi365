import { ActionIcon, Collapse, Group, NumberInput, Paper, SegmentedControl, Select, SimpleGrid, Stack, Text, TextInput, Textarea } from '@mantine/core';
import { IconArrowDown, IconArrowUp, IconChevronDown, IconTrash } from '@tabler/icons-react';
import { useState } from 'react';
import { DEFAULT_BANDS, TYPE_LABEL, UNIT_LABEL, type Bands, type Direction, type FieldType, type Unit } from '../api/templates';
import classes from './FieldEditor.module.css';

export interface FieldDraft {
  key: string;
  name: string;
  description: string;
  type: FieldType;
  unit: Unit;
  unitLabel: string;
  weight: number | '';
  direction: Direction;
  bands: Bands;
}

export function newField(weight: number): FieldDraft {
  return { key: crypto.randomUUID(), name: '', description: '', type: 'RATING_1_5', unit: 'INR', unitLabel: '',
    weight, direction: 'HIGHER_BETTER', bands: { ...DEFAULT_BANDS } };
}

const BAND_ROWS: { key: keyof Bands; score: number }[] = [
  { key: 'min5', score: 5 }, { key: 'min4', score: 4 }, { key: 'min3', score: 3 }, { key: 'min2', score: 2 },
];

/** One KPI: name, how it is marked and how much it counts; numeric KPIs also get unit, direction and score bands. */
export function FieldEditor({ field, index, count, errors, onChange, onMove, onRemove }: {
  field: FieldDraft;
  index: number;
  count: number;
  errors: Record<string, string>;
  onChange: (f: FieldDraft) => void;
  onMove: (dir: -1 | 1) => void;
  onRemove: () => void;
}) {
  const [open, setOpen] = useState(field.type === 'NUMERIC' || !field.name);
  const label = field.name || `KPI ${index + 1}`;
  const set = (patch: Partial<FieldDraft>) => onChange({ ...field, ...patch });
  return (
    <Paper className={`k-panel ${classes.row}`} p="md">
      <Group align="flex-start" wrap="nowrap" gap="sm">
        <Stack gap={2} className={classes.order}>
          <ActionIcon variant="subtle" size="sm" disabled={index === 0} onClick={() => onMove(-1)} aria-label={`Move ${label} up`}>
            <IconArrowUp size={14} />
          </ActionIcon>
          <ActionIcon variant="subtle" size="sm" disabled={index === count - 1} onClick={() => onMove(1)} aria-label={`Move ${label} down`}>
            <IconArrowDown size={14} />
          </ActionIcon>
        </Stack>
        <Stack gap="sm" style={{ flex: 1, minWidth: 0 }}>
          <Group align="flex-start" wrap="wrap" gap="sm">
            <TextInput label={`KPI name ${index + 1}`} labelProps={{ className: classes.hiddenLabel }} placeholder="e.g. Revenue closed"
                       value={field.name} error={errors.name} style={{ flex: '1 1 220px' }}
                       onChange={(e) => set({ name: e.currentTarget.value })} />
            <Select aria-label={`Type of ${label}`} data={Object.entries(TYPE_LABEL).map(([value, l]) => ({ value, label: l }))}
                    value={field.type} allowDeselect={false} w={220} error={errors.type}
                    onChange={(v) => { set({ type: v as FieldType }); if (v === 'NUMERIC') setOpen(true); }} />
            <NumberInput aria-label={`Weight of ${label}`} value={field.weight} min={1} max={100} allowDecimal={false}
                         suffix="%" w={96} error={errors.weight} className="k-num"
                         onChange={(v) => set({ weight: v === '' ? '' : Number(v) })} />
            <ActionIcon variant="subtle" color="gray" size="lg" onClick={() => setOpen((o) => !o)}
                        aria-label={`${open ? 'Hide' : 'Show'} details of ${label}`} aria-expanded={open}>
              <IconChevronDown size={18} style={{ transform: open ? 'rotate(180deg)' : undefined, transition: 'transform 160ms' }} />
            </ActionIcon>
            <ActionIcon variant="subtle" color="red" size="lg" onClick={onRemove} aria-label={`Remove ${label}`}>
              <IconTrash size={16} />
            </ActionIcon>
          </Group>
          <Collapse in={open} transitionDuration={180}>
            <Stack gap="sm" pt={4}>
              <Textarea label="What good looks like" autosize minRows={1} maxRows={4} value={field.description}
                        placeholder="Shown to the rater and the employee"
                        onChange={(e) => set({ description: e.currentTarget.value })} />
              {field.type === 'NUMERIC' && (
                <>
                  <Group gap="sm" wrap="wrap" align="flex-end">
                    <Select label="Unit" data={Object.entries(UNIT_LABEL).map(([value, l]) => ({ value, label: l }))}
                            value={field.unit} allowDeselect={false} w={180} error={errors.unit}
                            onChange={(v) => set({ unit: v as Unit })} />
                    {field.unit === 'CUSTOM' && (
                      <TextInput label="Unit name" placeholder="e.g. tickets" value={field.unitLabel} w={160}
                                 error={errors.unitLabel} onChange={(e) => set({ unitLabel: e.currentTarget.value })} />
                    )}
                    <SegmentedControl value={field.direction} onChange={(v) => set({ direction: v as Direction })}
                                      aria-label={`Direction of ${label}`}
                                      data={[{ value: 'HIGHER_BETTER', label: 'Higher is better' }, { value: 'LOWER_BETTER', label: 'Lower is better' }]} />
                  </Group>
                  <div>
                    <Text size="sm" fw={500} mb={4}>Score bands</Text>
                    <Text size="xs" c="dimmed" mb="xs">
                      Percent of target needed for each score. Below the score-2 line scores 1.
                    </Text>
                    <SimpleGrid cols={{ base: 2, xs: 4 }} spacing="xs" maw={480}>
                      {BAND_ROWS.map((b) => (
                        <NumberInput key={b.key} label={`Score ${b.score} from`} suffix="%" min={0} max={1000} decimalScale={2}
                                     value={field.bands[b.key]} className="k-num"
                                     onChange={(v) => set({ bands: { ...field.bands, [b.key]: v === '' ? 0 : Number(v) } })} />
                      ))}
                    </SimpleGrid>
                    {errors.bands && <Text size="xs" c="red" mt={4}>{errors.bands}</Text>}
                  </div>
                </>
              )}
            </Stack>
          </Collapse>
        </Stack>
      </Group>
    </Paper>
  );
}
