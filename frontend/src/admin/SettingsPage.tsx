import { useEffect, useState } from 'react';
import { Button, Group, NumberInput, Paper, SegmentedControl, Stack, Text, Title } from '@mantine/core';
import { api, useAction, useApi } from '../api/hooks';
import { Page } from '../layout/Page';
import { ErrorAlert } from '../components/ErrorAlert';

interface Settings {
  approvalLevels: number;
  challengeWindowDays: number;
}

const KEY = ['company', 'settings'];

export function SettingsPage() {
  const q = useApi<Settings>(KEY, '/api/company/settings');
  const [s, setS] = useState<Settings | null>(null);
  useEffect(() => { if (q.data) setS(q.data); }, [q.data]);
  const save = useAction((b: Settings) => api<Settings>('/api/company/settings', { method: 'PATCH', body: b }),
    { invalidate: [KEY], success: 'Settings saved' });
  if (!s) return <Page title="Settings"><ErrorAlert error={q.error} /></Page>;
  const changed = q.data && (q.data.approvalLevels !== s.approvalLevels || q.data.challengeWindowDays !== s.challengeWindowDays);
  return (
    <Page title="Settings" intro="How reviews flow in your company. Changes apply to the next cycle you open.">
      <ErrorAlert error={save.error} />
      <Paper className="k-panel" p="xl" maw={640}>
        <Stack gap="xl">
          <Stack gap="xs">
            <Title order={3}>Approvals</Title>
            <Text size="sm" c="dimmed">
              After a manager rates someone, the rating goes to the manager's manager, then the next one up, for this many levels.
              With none, the employee sees the rating as soon as it is submitted.
            </Text>
            <SegmentedControl value={String(s.approvalLevels)} onChange={(v) => setS({ ...s, approvalLevels: Number(v) })}
                              aria-label="Approval levels" w="fit-content"
                              data={[{ value: '0', label: 'None' }, { value: '1', label: '1 level' }, { value: '2', label: '2 levels' }, { value: '3', label: '3 levels' }]} />
          </Stack>
          <Stack gap="xs">
            <Title order={3}>Challenge window</Title>
            <Text size="sm" c="dimmed">Days an employee has to accept or challenge an approved rating. After that it becomes final.</Text>
            <NumberInput value={s.challengeWindowDays} min={1} max={60} allowDecimal={false} w={140} suffix=" days"
                         aria-label="Challenge window in days"
                         onChange={(v) => setS({ ...s, challengeWindowDays: v === '' ? 1 : Number(v) })} />
          </Stack>
          <Group justify="flex-end">
            <Button disabled={!changed} loading={save.isPending} onClick={() => save.mutate(s)}>Save settings</Button>
          </Group>
        </Stack>
      </Paper>
    </Page>
  );
}
