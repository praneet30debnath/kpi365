import { Group, Paper, Stack, Text } from '@mantine/core';
import { IconChevronRight } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useApi } from '../api/hooks';
import type { ReviewSummary } from '../api/reviews';
import { Page } from '../layout/Page';
import { ScoreMeter } from '../components/ScoreMeter';
import { ErrorAlert } from '../components/ErrorAlert';
import classes from './Lists.module.css';

export function ApprovalsPage() {
  const q = useApi<ReviewSummary[]>(['approvals'], '/api/approvals');
  return (
    <Page title="Approvals" intro="Ratings waiting for you to approve or send back. Each one moves to the next approver once you decide.">
      <ErrorAlert error={q.error} />
      {q.isSuccess && q.data.length === 0 && <Paper className="k-panel" p="xl"><Text c="dimmed">Nothing waiting for your approval.</Text></Paper>}
      <Stack gap="sm">
        {(q.data ?? []).map((r) => (
          <Paper key={r.id} component={Link} to={`/reviews/${r.id}`} className={`k-panel ${classes.card}`} p="md">
            <Group justify="space-between" wrap="nowrap">
              <Stack gap={2}>
                <Text fw={650}>{r.employee.name}</Text>
                <Text size="sm" c="dimmed">{r.cycleName} · rated by {r.rater?.name}</Text>
              </Stack>
              <Group gap="md" wrap="nowrap">
                <ScoreMeter score={r.finalScore == null ? null : Number(r.finalScore)} />
                <IconChevronRight size={18} color="var(--k-ink-soft)" />
              </Group>
            </Group>
          </Paper>
        ))}
      </Stack>
    </Page>
  );
}
