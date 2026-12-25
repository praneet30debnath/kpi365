import { useMemo, useState } from 'react';
import { Button, Paper, Select, Table, Text } from '@mantine/core';
import { IconDownload, IconFileUpload } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { downloadFile } from '../api/client';
import { useApi } from '../api/hooks';
import { REVIEWS_KEY, type ReviewSummary } from '../api/reviews';
import { useAuth } from '../auth/AuthContext';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ScoreMeter } from '../components/ScoreMeter';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';
import { CsvUpload } from '../components/CsvUpload';

/** Everyone below me, read-only; rows I rate link to the rating form. Defaults to the open cycle. */
export function TeamPage() {
  const { user } = useAuth();
  const [cycleId, setCycleId] = useState<string | null>(null);
  const mine = useApi<ReviewSummary[]>([...REVIEWS_KEY, 'mine'], '/api/reviews/mine');
  const team = useApi<ReviewSummary[]>([...REVIEWS_KEY, 'team', cycleId], `/api/team${cycleId ? `?cycleId=${cycleId}` : ''}`);
  const [uploading, setUploading] = useState(false);
  const [exportError, setExportError] = useState<unknown>(null);

  // Managers can't list cycles; the ones they know are the ones they have a review in.
  const cycles = useMemo(() => {
    const seen = new Map<string, string>();
    (mine.data ?? []).forEach((r) => seen.set(r.cycleId, r.cycleName));
    (team.data ?? []).forEach((r) => seen.set(r.cycleId, r.cycleName));
    return [...seen].map(([value, label]) => ({ value, label }));
  }, [mine.data, team.data]);
  const rows = team.data ?? [];
  const shownCycle = cycleId ?? rows[0]?.cycleId ?? null;
  const iRate = rows.some((r) => r.rater?.id === user?.id);

  return (
    <Page title="My team" intro="Everyone who reports to you, directly or further down. You can rate the people you are rater for."
          actions={(
            <>
              {cycles.length > 1 && (
                <Select aria-label="Cycle" data={cycles} value={shownCycle} allowDeselect={false} w={180} onChange={setCycleId} />
              )}
              {iRate && shownCycle && (
                <Button variant="default" leftSection={<IconFileUpload size={16} />} onClick={() => setUploading(true)}>Upload marks</Button>
              )}
              <Button variant="default" leftSection={<IconDownload size={16} />} disabled={rows.length === 0}
                      onClick={() => downloadFile(`/api/team/export.csv${shownCycle ? `?cycleId=${shownCycle}` : ''}`, 'team.csv').catch(setExportError)}>
                Export CSV
              </Button>
            </>
          )}>
      <ErrorAlert error={team.error ?? exportError} />
      {team.isSuccess && rows.length === 0 ? (
        <Paper className="k-panel" p="xl"><Text c="dimmed">Nobody reports to you in this cycle. People you manage appear here once a cycle is open.</Text></Paper>
      ) : (
        <TablePanel>
          <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover miw={620}>
            <Table.Thead>
              <Table.Tr><Table.Th>Person</Table.Th><Table.Th>Rater</Table.Th><Table.Th>Status</Table.Th><Table.Th>Score</Table.Th></Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {rows.map((r) => (
                <Table.Tr key={r.id}>
                  <Table.Td><Text component={Link} to={`/reviews/${r.id}`} fw={600} size="sm" c="var(--k-ink)">{r.employee.name}</Text></Table.Td>
                  <Table.Td>
                    {r.rater?.id === user?.id ? <Text size="sm" fw={600} c="var(--mantine-primary-color-filled)">You</Text> : r.rater?.name ?? <Text span c="dimmed">—</Text>}
                  </Table.Td>
                  <Table.Td><StateBadge state={r.state} /></Table.Td>
                  <Table.Td><ScoreMeter score={r.finalScore == null ? null : Number(r.finalScore)} hiddenReason={r.rater?.id === user?.id ? 'unscored' : 'hidden'} /></Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </TablePanel>
      )}
      {shownCycle && (
        <CsvUpload<{ updated: number }> title="Upload marks" endpoint={`/api/cycles/${shownCycle}/actuals/import`} opened={uploading}
                                        onClose={() => setUploading(false)} invalidate={[REVIEWS_KEY]}
                                        describe={(r) => `${r.updated} ${r.updated === 1 ? 'mark' : 'marks'} saved`}
                                        help={<>Columns: <b>employee_email</b>, <b>field</b> (the KPI name) and <b>value</b>: a number for numeric KPIs, 1–5 for ratings, yes or no. Only people you rate, and only before you submit. If any row has a problem, nothing is saved.</>} />
      )}
    </Page>
  );
}
