import { useState, type FormEvent } from 'react';
import { Button, Group, Modal, SimpleGrid, Stack, Table, Text, TextInput } from '@mantine/core';
import { IconPlus } from '@tabler/icons-react';
import { Link, useNavigate } from 'react-router-dom';
import { api, useAction, useApi } from '../api/hooks';
import { CYCLES_KEY, formatDate, todayUtc, type CycleView } from '../api/reviews';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';

export function CyclesPage() {
  const list = useApi<CycleView[]>(CYCLES_KEY, '/api/cycles');
  const [creating, setCreating] = useState(false);
  return (
    <Page title="Review cycles" intro="A cycle is one round of reviews, like a quarter. One cycle can be open at a time."
          actions={<Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>New cycle</Button>}>
      <ErrorAlert error={list.error} />
      <TablePanel>
        <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover miw={640}>
          <Table.Thead>
            <Table.Tr><Table.Th>Cycle</Table.Th><Table.Th>Period</Table.Th><Table.Th>Targets lock</Table.Th><Table.Th>Ratings due</Table.Th><Table.Th>Status</Table.Th></Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {(list.data ?? []).map((c) => (
              <Table.Tr key={c.id}>
                <Table.Td><Text component={Link} to={`/admin/cycles/${c.id}`} fw={600} size="sm" c="var(--k-ink)">{c.name}</Text></Table.Td>
                <Table.Td>{formatDate(c.startDate)} – {formatDate(c.endDate)}</Table.Td>
                <Table.Td>{formatDate(c.targetLockDate)}</Table.Td>
                <Table.Td>{formatDate(c.ratingDeadline)}</Table.Td>
                <Table.Td><StateBadge state={c.status} /></Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
        {list.isSuccess && list.data.length === 0 && (
          <Text c="dimmed" p="lg">No cycles yet. Create one, check everyone has a KPI template, then open it.</Text>
        )}
      </TablePanel>
      <CreateCycleModal opened={creating} onClose={() => setCreating(false)} />
    </Page>
  );
}

function plusDays(d: string, n: number) {
  const x = new Date(`${d}T00:00:00Z`);
  x.setUTCDate(x.getUTCDate() + n);
  return x.toISOString().slice(0, 10);
}

function CreateCycleModal({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const navigate = useNavigate();
  const start = todayUtc();
  const [f, setF] = useState({ name: '', startDate: start, endDate: plusDays(start, 89), targetLockDate: plusDays(start, 14),
    ratingDeadline: plusDays(start, 89 + 14) }); // rated in the two weeks after the period
  const create = useAction((b: typeof f) => api<CycleView>('/api/cycles', { method: 'POST', body: { ...b, name: b.name.trim() } }),
    { invalidate: [CYCLES_KEY] });
  function submit(e: FormEvent) {
    e.preventDefault();
    create.mutate(f, { onSuccess: (c) => { onClose(); navigate(`/admin/cycles/${c.id}`); } });
  }
  const date = (key: keyof typeof f, label: string, description?: string) => (
    <TextInput type="date" label={label} description={description} value={f[key]} required
               onChange={(e) => setF({ ...f, [key]: e.currentTarget.value })} />
  );
  return (
    <Modal opened={opened} onClose={onClose} title="New cycle" centered size="lg">
      <form onSubmit={submit}>
        <Stack>
          <ErrorAlert error={create.error} />
          <TextInput label="Name" placeholder="Q1 2027" required data-autofocus value={f.name}
                     onChange={(e) => setF({ ...f, name: e.currentTarget.value })} />
          <SimpleGrid cols={{ base: 1, xs: 2 }}>
            {date('startDate', 'Period starts', 'The work being reviewed')}
            {date('endDate', 'Period ends')}
            {date('targetLockDate', 'Targets lock on', 'Within the period. After this only an Admin can change targets')}
            {date('ratingDeadline', 'Ratings due', 'Usually after the period ends (up to 60 days). Reminders start two days before')}
          </SimpleGrid>
          <Group justify="flex-end">
            <Button variant="default" onClick={onClose}>Cancel</Button>
            <Button type="submit" loading={create.isPending} disabled={!f.name.trim()}>Create cycle</Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
