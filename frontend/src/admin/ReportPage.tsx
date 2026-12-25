import { useMemo, useState } from 'react';
import { Button, Table, Text } from '@mantine/core';
import { IconDownload } from '@tabler/icons-react';
import { Link, useParams } from 'react-router-dom';
import { downloadFile } from '../api/client';
import { useApi } from '../api/hooks';
import { CYCLES_KEY, type CycleView, type PersonRef } from '../api/reviews';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ScoreMeter } from '../components/ScoreMeter';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';
import { SCORE_COLORS, scoreInk } from '../theme';

interface ReportRow {
  employee: { id: string; name: string; email: string };
  roleTitle: string | null;
  department: string | null;
  rater?: PersonRef;
  state: string;
  finalScore?: number;
  items: { field: string; score: number | null }[];
}

export function ReportPage() {
  const { id } = useParams();
  const cycle = useApi<CycleView>([...CYCLES_KEY, id], `/api/cycles/${id}`);
  const report = useApi<ReportRow[]>([...CYCLES_KEY, id, 'report'], `/api/cycles/${id}/report`);
  const [error, setError] = useState<unknown>(null);
  const fields = useMemo(() => {
    const seen = new Set<string>();
    (report.data ?? []).forEach((r) => r.items.forEach((i) => seen.add(i.field)));
    return [...seen];
  }, [report.data]);

  return (
    <Page title={`${cycle.data?.name ?? 'Cycle'} report`} intro={<>Scores for everyone in the cycle except you. <Link to={`/admin/cycles/${id}`}>Back to the cycle</Link></>}
          actions={(
            <Button variant="default" leftSection={<IconDownload size={16} />}
                    onClick={() => downloadFile(`/api/cycles/${id}/report.csv`, `${cycle.data?.name ?? 'cycle'} report.csv`).catch(setError)}>
              Download CSV
            </Button>
          )}>
      <ErrorAlert error={report.error ?? error} />
      <TablePanel>
        <Table verticalSpacing="sm" horizontalSpacing="md" highlightOnHover miw={640 + fields.length * 90} stickyHeader>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Employee</Table.Th>
              <Table.Th>Rater</Table.Th>
              <Table.Th>Status</Table.Th>
              <Table.Th>Final score</Table.Th>
              {fields.map((f) => <Table.Th key={f} ta="center">{f}</Table.Th>)}
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {(report.data ?? []).map((r) => {
              const scores = new Map(r.items.map((i) => [i.field, i.score]));
              return (
                <Table.Tr key={r.employee.id}>
                  <Table.Td>
                    <Text fw={600} size="sm">{r.employee.name}</Text>
                    <Text size="xs" c="dimmed">{[r.roleTitle, r.department].filter(Boolean).join(', ')}</Text>
                  </Table.Td>
                  <Table.Td>{r.rater?.name ?? <Text span c="dimmed">—</Text>}</Table.Td>
                  <Table.Td><StateBadge state={r.state} /></Table.Td>
                  <Table.Td><ScoreMeter score={r.finalScore == null ? null : Number(r.finalScore)} /></Table.Td>
                  {fields.map((f) => {
                    const s = scores.get(f);
                    return (
                      <Table.Td key={f} ta="center">
                        {s ? (
                          <Text span className="k-num" fw={700} ff="heading" size="sm"
                                style={{ display: 'inline-block', minWidth: 26, padding: '1px 8px', borderRadius: 6,
                                  background: SCORE_COLORS[s - 1], color: scoreInk(s) }}>{s}</Text>
                        ) : <Text span c="dimmed">·</Text>}
                      </Table.Td>
                    );
                  })}
                </Table.Tr>
              );
            })}
          </Table.Tbody>
        </Table>
        {report.isSuccess && report.data.length === 0 && <Text c="dimmed" p="lg">No reviews in this cycle yet.</Text>}
      </TablePanel>
    </Page>
  );
}
