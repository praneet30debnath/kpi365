import { Badge, Group, Paper, Stack, Text } from '@mantine/core';
import { Link } from 'react-router-dom';
import { useApi } from '../api/hooks';
import type { DisputeRow } from '../api/reviews';
import { Page } from '../layout/Page';
import { ErrorAlert } from '../components/ErrorAlert';
import classes from '../reviews/Lists.module.css';

export function DisputesPage() {
  const q = useApi<DisputeRow[]>(['disputes'], '/api/disputes');
  return (
    <Page title="Disputes" intro="Ratings employees have challenged. Open one to read the review and decide. You can't decide one you rated or approved.">
      <ErrorAlert error={q.error} />
      {q.isSuccess && q.data.length === 0 && <Paper className="k-panel" p="xl"><Text c="dimmed">No open disputes.</Text></Paper>}
      <Stack gap="sm">
        {(q.data ?? []).map((d) => (
          <Paper key={d.reviewId} component={Link} to={`/reviews/${d.reviewId}`} className={`k-panel ${classes.card}`} p="lg">
            <Stack gap="xs">
              <Group justify="space-between">
                <Text fw={650}>{d.employee.name} <Text span c="dimmed" fw={400} size="sm">· rated by {d.rater?.name ?? '—'}</Text></Text>
                <Group gap="xs">
                  {d.blocked && <Badge color="red" variant="light" tt="none">No Admin can decide this</Badge>}
                  <Text size="xs" c="dimmed">{new Date(d.createdAt).toLocaleDateString()}</Text>
                </Group>
              </Group>
              <Text size="sm" style={{ whiteSpace: 'pre-wrap' }}>{d.reason}</Text>
              {d.skipLevelComment && <Text size="sm" c="dimmed">{d.skipLevel?.name}: {d.skipLevelComment}</Text>}
              {d.blocked && (
                <Text size="xs" c="dimmed">Everyone with Admin rights rated or approved this review. Ask the platform owner to make another person an Admin.</Text>
              )}
            </Stack>
          </Paper>
        ))}
      </Stack>
    </Page>
  );
}
